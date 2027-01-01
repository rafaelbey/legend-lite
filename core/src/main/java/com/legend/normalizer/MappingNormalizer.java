package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.SynthFqn;
import com.legend.error.CatalogFeature;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.UnsupportedMappingException;
import com.legend.protocol.Multiplicity;
import com.legend.model.NormalizedModel;
import com.legend.model.ParsedModel;
import com.legend.model.PoisonKey;
import com.legend.protocol.TypeExpression;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.ClassDefinition;
import com.legend.model.CleanSheetMappingDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.DatabaseDefinition;
import com.legend.model.EnumDefinition;
import com.legend.model.EnumerationMapping;
import com.legend.model.FilterMapping;
import com.legend.model.FunctionDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.MappingInclude;
import com.legend.model.PackageableElement;
import com.legend.model.PropertyMapping;
import com.legend.protocol.Realization;
import com.legend.model.RelationalOperation;
import com.legend.model.SynthHat;
import com.legend.model.Withheld;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
/**
 * Legacy Mapping DSL desugarer. Translates every legacy
 * {@link LegacyMappingDefinition} into clean-sheet function form per
 * {@code docs/MAPPING_LEGACY_TO_FUNCTION.md}. The engine has no such
 * translator: it compiles the legacy DSL into its mapping metamodel
 * ({@code HelperRelationalBuilder}, {@code RelationalCompilerExtension})
 * and generates SQL from that metamodel ({@code pureToSQLQuery.pure}).
 * Every rule here that shapes rows cites the engine line it follows
 * (docs/TRANSLATOR_AUDIT_2026_09_15.md); a rule without a line is ours.
 *
 * <h2>Per class mapping</h2>
 * Synthesizes one {@code Class[*]}-returning function per
 * {@link ClassMapping}. Two Relational source-path variants:
 * <ul>
 *   <li><b>View-backed</b> ({@code mainTable} resolves to a
 *       {@link DatabaseDefinition.ViewDefinition}): expand view as
 *       macro &mdash; rewrite PMs through view column mappings, apply
 *       view-level {@code ~filter}/{@code ~distinct}/{@code ~groupBy},
 *       then continue with the table pipeline.</li>
 *   <li><b>Table-backed</b> (default): {@code tableReference(db, t)}
 *       as source.</li>
 * </ul>
 *
 * <p>Common pipeline structure:
 * <pre>
 *   &lt;source&gt;
 *     -&gt; join(~alias: tableReference(...), {s,t | cond})*           // intermediate hops + JoinNav hoisting
 *     -&gt; legacyNavigate(~slot: getAll(T), {sr,tr | cond})*          // class-typed final hops + OE fallbacks
 *     -&gt; filter(r | &lt;inlined predicate&gt;)?                       // ~filter Direct + JoinMediated
 *     -&gt; groupBy(~[keys], ~[aggs])?                                  // ~groupBy
 *     -&gt; distinct()?                                                 // ~distinct
 *     -&gt; map(r | ^Class(&lt;fields&gt;))
 * </pre>
 *
 * <h2>Per relational association mapping</h2>
 * Synthesizes one {@code (A[1], B[1]) -> Boolean[1]} predicate
 * function whose body uses {@code legacyAssocPredicate} to bridge the
 * physical-column lambda to instance-level parameters
 * (doc &sect;5.6.1). Multi-hop AssociationMappings emit chained
 * predicates with intermediate row bindings.
 *
 * <h2>Helpers emitted</h2>
 * <ul>
 *   <li>{@code legacyNavigate} &mdash; pipeline step, symmetric to
 *       clean-sheet {@code navigate}. Binds a named slot to a class
 *       instance reached via a physical-column predicate
 *       ({@code docs/MAPPING_LEGACY_TO_FUNCTION.md} &sect;2.1).</li>
 *   <li>{@code legacyAssocPredicate} &mdash; row-extraction adapter
 *       for AssociationMapping predicate function bodies
 *       (doc &sect;2.2).</li>
 * </ul>
 *
 * <h2>Hand-written clean-sheet mappings</h2>
 * Bypass this phase: their realizing functions are already Pure
 * expressions written by the user.
 */
public final class MappingNormalizer {

    private MappingNormalizer() {}

    // ====================================================================
    // Entry point
    // ====================================================================

    /** Desugar legacy mapping DSL (E.1) into synthesized realizing
     * functions. {@code model} MUST be {@code ModelBuilder.from(parsed)}
     * for the SAME parsed (shared resolution view); the index is owned by {@link ModelNormalizer}/tests —
     * this phase is a pure function of {@code (parsed, model)}. */
    public static NormalizedModel normalize(ParsedModel parsed, ModelBuilder model) {
        // the final audit of 9af16fbe58's J5 (2026-11-14): this entry, and the tolerant one, asked nothing
        com.legend.base.RunScope.planning("normalize a model's mappings (phase E)");
        return normalize(parsed, model, null);
    }

    /** TOLERANT variant (module compile): a non-null {@code wallSink}
     * collects per-mapping normalization walls (element FQN &rarr; first
     * error line) and EXCLUDES those mappings instead of throwing. */
    public static NormalizedModel normalize(ParsedModel parsed, ModelBuilder model,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink) {
        com.legend.base.RunScope.planning("normalize a model's mappings (phase E)");
        SynthesizedNames names = new SynthesizedNames(parsed);
        LiftedViews views = new LiftedViews(parsed, model, names);
        views.liftAll(wallSink);
        // E.1 alone, as a test reads it: every mapping expanded now
        return normalize(parsed, model, wallSink, views, names).expanded();
    }

    /** {@code views}: the lifted view bodies (E.5), built by the caller BEFORE
     *  this phase and read by every view-expansion site through the mapping
     *  handle — never computed here twice. {@code names}: the names a mapping's
     *  own text is written in, which each mapping's record carries its section of.
     *
     *  <p>THE NORMALIZER ON DEMAND (docs/designs/2026-12-16-normalizer-on-demand.md): every legacy mapping's
     *  record is checked here (the pre-pass, on every route); a STRICT build leaves each one's expansion -- its
     *  compiled binding table and realizing functions -- waiting for the first lookup that needs it
     *  ({@link NormalizedModel#expansions}, run by the index); a TOLERANT build ({@code wallSink}, the module compile)
     *  diagnoses the whole module at once, so it expands each mapping here, walling a failure, as before. */
    static NormalizedModel normalize(ParsedModel parsed, ModelBuilder model,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink, LiftedViews views,
            SynthesizedNames names) {
        Objects.requireNonNull(parsed, "parsed");
        Objects.requireNonNull(model, "model");
        List<com.legend.model.MappingExpansion> expansions = new ArrayList<>();
        // every mapping's expansion, run now or waiting: the compile route reads the functions it types from it
        List<com.legend.model.MappingExpansion> records = new ArrayList<>();
        List<PackageableElement> out = new ArrayList<>(parsed.elements().size());
        List<FunctionDefinition> lifted = new ArrayList<>();
        java.util.Map<String, LegacyMappingDefinition> legacySurfaces =
                new java.util.LinkedHashMap<>();
        // store substitutions resolved ONCE for every mapping, include order (stamped on each)
        java.util.Map<String, java.util.Map<String, String>> resolvedStores =
                StoreSubstitutionRewrite.resolveAllStores(parsed.elements().stream()
                        .filter(LegacyMappingDefinition.class::isInstance)
                        .map(LegacyMappingDefinition.class::cast).toList(), model);
        // EVERY mapping's pre-pass runs to completion first (cycles, declared keys, extends, implicit inheritance, store
        // refs, implicit ops), then the graph-wide mapped-class fact is
        // fixed — a mapping's synthesis never depends on which mappings
        // normalized before it (T4.1 step 2, verified item 1).
        java.util.Map<String, ResolvedMapping> resolved =
                MappingPrePass.run(parsed, model, wallSink, views, names);
        for (PackageableElement el : parsed.elements()) {
            if (el instanceof LegacyMappingDefinition md) {
                ResolvedMapping pp = resolved.get(md.qualifiedName());
                if (pp == null) {
                    continue;   // walled by the pre-pass (tolerant build)
                }
                legacySurfaces.put(md.qualifiedName(), pp.surface());
                // Rewrite legacy surface -> canonical binding table; the legacy
                // record does NOT flow past Phase E (CLEAN_SHEET_INVERSION §1.5).
                // What this mapping's synthesis learns rides its own ledger,
                // stamped on the compiled mapping — never the shared index.
                LegacyExpansion expansion = new LegacyExpansion(pp, model,
                        resolvedStores.getOrDefault(md.qualifiedName(), java.util.Map.of()),
                        resolved);
                records.add(expansion);
                if (wallSink == null) {
                    // expanded when first needed (the index runs it at most once)
                    expansions.add(expansion);
                    continue;
                }
                try {
                    LegacyExpansion.Written x = withElement(md.qualifiedName(), expansion::write);
                    out.add(x.mapping());
                    lifted.addAll(x.functions());
                } catch (ModelException e) {
                    if (wallSink == null || e.element() == null) {
                        throw e;
                    }
                    wallSink.putIfAbsent(e.element(),
                            String.valueOf(e.getMessage()).split("\n")[0]);
                }
            } else if (el instanceof CleanSheetMappingDefinition canonical) {
                // Clean-sheet (Door 1/3) mapping: the pre-E surface tree is
                // translated to the compiled binding table here — inline
                // bodies lambda-lift, ref bindings keep the user's FQN, and
                // EVERY relational binding stamps its source
                // (CLEAN_SHEET_INVERSION §5.3; census 2026-08-30).
                try {
                    out.add(withElement(canonical.qualifiedName(),
                            () -> cleanSheetToCanonical(canonical, model, lifted)));
                } catch (ModelException e) {
                    if (wallSink == null || e.element() == null) {
                        throw e;
                    }
                    wallSink.putIfAbsent(e.element(),
                            String.valueOf(e.getMessage()).split("\n")[0]);
                }
            } else {
                out.add(el);
            }
        }
        // Lifted realizing functions are ordinary top-level elements
        // (docs/CLEAN_SHEET_INVERSION.md §1) — appended after the
        // structural elements, never stored on the mapping record.
        out.addAll(lifted);
        return new NormalizedModel(out, parsed.imports(), legacySurfaces, expansions, records);
    }

    /**
     * ONE legacy mapping's expansion: its synthesis ({@link #normalizeMapping}, unchanged) over the record its
     * pre-pass resolved. Run once: by the index at the first lookup that needs the
     * mapping (a strict build), or here at once (a tolerant build). Its ledger is its own, made when it runs, so a
     * mapping's expansion never depends on when it runs (the record's spike 2: every mapping of the benchmark and
     * stress models expanded after the model was built is the one phase E expanded).
     */
    private static final class LegacyExpansion implements com.legend.model.MappingExpansion {
        private final ResolvedMapping pp;
        private final ModelBuilder model;
        private final java.util.Map<String, String> stores;
        private final java.util.Map<String, ResolvedMapping> resolved;
        private final List<String> mappedClasses;
        private final List<String> substitutedStores;

        LegacyExpansion(ResolvedMapping pp, ModelBuilder model, java.util.Map<String, String> stores,
                java.util.Map<String, ResolvedMapping> resolved) {
            this.pp = pp;
            this.model = model;
            this.stores = stores;
            this.resolved = resolved;
            List<String> classes = new ArrayList<>();
            for (ClassMapping cm : pp.surface().classMappings()) {
                classes.add(cm.className());
            }
            this.mappedClasses = List.copyOf(classes);
            List<String> substituted = new ArrayList<>();
            for (com.legend.model.MappingInclude inc : pp.surface().includes()) {
                for (com.legend.model.MappingInclude.StoreSubstitution sub : inc.substitutions()) {
                    substituted.add(sub.originalStore());
                    substituted.add(sub.replacementStore());
                }
            }
            this.substitutedStores = List.copyOf(substituted);
        }

        /** The compiled binding table and the realizing functions, as written. */
        record Written(MappingDefinition mapping, List<FunctionDefinition> functions) {
        }

        @Override
        public String mappingFqn() {
            return pp.qualifiedName();
        }

        @Override
        public List<String> mappedClasses() {
            return mappedClasses;
        }

        @Override
        public List<String> substitutedStores() {
            return substitutedStores;
        }

        @Override
        public Expanded expand() {
            // a model error a strict build records is the model's error, placed at the mapping; a gap of lite's that
            // keeps the whole mapping from expanding passes as it is: the index refuses the mapping when it is used
            Written x;
            try {
                x = write();
            } catch (ModelException e) {
                if (e.element() != null) {
                    throw e;
                }
                throw ModelException.attributed(e, pp.qualifiedName());
            }
            return new Expanded(x.mapping(), x.functions());
        }

        @Override
        public com.legend.model.MappingExpansion.@com.legend.base.Nullable Refusal structure() {
            return MappingValidation.structure(pp, model);
        }

        @Override
        public List<com.legend.model.MappingExpansion.PropertyTyping> propertyTypings(
                java.util.function.Predicate<String> typedWithoutRefusal) {
            return M2mTypings.of(pp, model, typedWithoutRefusal);
        }

        @Override
        public List<com.legend.model.MappingExpansion.ModelJoinTyping> modelJoins() {
            return M2mTypings.modelJoins(pp, model);
        }

        @Override
        public List<com.legend.model.MappingExpansion.Program> aggregateTypings() {
            return M2mTypings.aggregateTypings(pp);
        }

        @Override
        public List<String> relationFunctions() {
            return M2mTypings.relationFunctions(pp);
        }

        @Override
        public List<FunctionDefinition> functionsOfPure() {
            return checkedFunctions(pp, new MappingLedger(MappingLedger.mappedInClosure(pp, resolved)));
        }

        Written write() {
            MappingLedger ledger = new MappingLedger(MappingLedger.mappedInClosure(pp, resolved));
            List<FunctionDefinition> lifted = new ArrayList<>();
            return new Written(normalizeMapping(pp, lifted, stores, ledger), lifted);
        }
    }

    /**
     * Attach the ELEMENT FQN to any {@link com.legend.error.ModelException}
     * escaping {@code work} — ONE wrap covers every throw inside a mapping's
     * normalization, so the driver can decorate with the element's
     * {@code [line:col]} (positions wave).
     */
    static <T> T withElement(String elementFqn, Supplier<T> work) {
        try {
            return work.get();
        } catch (ModelException e) {
            if (e.element() != null) {
                throw e;
            }
            throw ModelException.attributed(e, elementFqn);
        } catch (com.legend.error.UnsupportedMappingException
                | com.legend.error.MappingResolutionException e) {
            // DELIBERATE walls get element attribution too — a module
            // compile's drop-and-wall needs the identity. Genuine bugs
            // (NPE, ISE) stay RAW: they must fail the build, never
            // silently wall an element away.
            throw new ModelException(
                    com.legend.error.LegendCompileException.Phase.NORMALIZE,
                    e.getMessage(), elementFqn);
        }
    }

    private static MappingDefinition normalizeMapping(ResolvedMapping pp,
                                                     List<FunctionDefinition> lifted,
                                                     java.util.Map<String, String> resolvedStores,
                                                     MappingLedger ledger) {
        // the pre-pass (MappingPrePass) already ran for every mapping
        Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys = pp.declaredKeys();
        // MULTI-HOP association ends injected as class-typed Join PMs (Option
        // A, docs/MAPPING_LEGACY_TO_FUNCTION.md §5.6.1b): the record's view,
        // the sets it checked (the normalizer on demand: computed once)
        ResolvedMapping md = pp.expansionView();

        // A class mapped through MULTIPLE set IDs synthesizes its ROOT set
        // only — .all() dispatches to the root; non-root sets await the H5
        // set-ID dispatch story (ModelBuilder's R2 already guaranteed the
        // one-root shape).
        Map<String, Long> mappingsPerClass = setsPerClass(md);
        Map<String, String> extended = extended(md, mappingsPerClass);
        List<MappingDefinition.ClassBinding> classBindings =
                new ArrayList<>(md.classMappings().size());
        Set<String> unionRooted = new HashSet<>();
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.Union un) {
                unionRooted.add(un.className());
            }
        }
        for (ClassMapping cm : md.classMappings()) {
            boolean ofItsOwn = setDiscriminated(mappingsPerClass, cm);
            if (ofItsOwn && !unionRooted.contains(cm.className())) {
                // .all() over several sets with no root means nothing: each set is bound by its id alone
                ledger.poison(new PoisonKey.ForClass(cm.className()),
                        new Withheld("class is mapped through multiple set IDs;"
                                + " .all() over multi-set mappings"
                                + " (implicit union) is a roadmap"
                                + " feature", CatalogFeature.SEVERAL_SETS));
            }
            String invalid = pp.invalidReason(cm);
            if (invalid != null) {
                if (ofItsOwn) {
                    ledger.poison(new PoisonKey.ForSet(cm.className(), ResolvedMapping.idOf(cm)), invalid);
                } else {
                    ledger.withhold(cm, new Withheld(invalid, null));
                }
                continue;
            }
            recordFacts(md, cm, ledger);
            lifted.add(synthesizeClassMapping(md, cm, ofItsOwn, ledger.mapped(), extended));
            List<MappingDefinition.ClassBinding.AggregateViewFacts> views = List.of();
            if (!ofItsOwn && cm instanceof ClassMapping.Relational main && main.aggregation() != null) {
                // each view compiles as any set does, under its own id and never the root; the main set's binding
                // carries what the views state, for the router (AggregationAwareRouting)
                for (ClassMapping.AggregateView view : main.aggregation().views()) {
                    lifted.add(synthesizeClassMapping(md, view.set(), true, ledger.mapped(), Map.of()));
                    classBindings.add(binding(md, view.set(), true, declaredKeys, List.of()));
                }
                views = AggregateViewLift.facts(main);
            }
            classBindings.add(binding(md, cm, ofItsOwn, declaredKeys, views));
        }
        // a set the mapping writes and the model does not keep (a merge Operation): a line that goes to it is refused
        // with this reason, never read from another set of its class
        for (LegacyMappingDefinition.WrittenSet set : md.raw().writtenSets()) {
            if (md.set(set.id()) == null) {
                ledger.poison(new PoisonKey.ForSet(set.className(), set.id()),
                        "a class mapping of its kind is not supported yet");
            }
        }
        // ENGINE ROUTER PARITY (include direction): union/inheritance route
        // classification happens in the QUERIED mapping's closure. A class
        // mapped in an INCLUDED mapping whose set-routed property targets a
         List<MappingDefinition.AssociationBinding> assocBindings =
                new ArrayList<>(md.associationMappings().size());
        List<AssociationMapping> associations = md.associationMappings();
        for (int position = 0; position < associations.size(); position++) {
            AssociationMapping am = associations.get(position);
            // the record refused it (MappingReferences, the normalizer on
            // demand, 2026-12-16): poisoned with its reason, never synthesized
            // — a strict build rejected it in the pre-pass already
            String invalidAssociation = pp.invalidAssociationReason(position);
            AssociationDefinition mapped = md.association(position);
            String association = mapped != null ? mapped.qualifiedName() : am.associationName();
            if (invalidAssociation != null) {
                ledger.poison(new PoisonKey.ForAssociation(association), invalidAssociation);
                continue;
            }
            // null => multi-hop association (per-end navigation above).
            FunctionDefinition fn = AssociationSynthesis.synthesizeAssociationMapping(md, position, ledger);
            if (fn != null) {
                lifted.add(fn);
                // a predicate is written of an association the model has
                AssociationDefinition ad = java.util.Objects.requireNonNull(mapped);
                assocBindings.add(new MappingDefinition.AssociationBinding(ad.qualifiedName(), fn.qualifiedName(),
                        AssociationSynthesis.ends(ad, md.resolvedAssociation(position))));
            }
        }
        // includes survive the rewrite unchanged — one shared MappingInclude type.
        // Enumeration mappings are FLATTENED here (own + includes',
        // transitively): the fact rides the compiled artifact, so no
        // post-compile consumer re-derives it from the legacy surface.
        return new MappingDefinition(
                md.qualifiedName(),
                md.includes(),
                classBindings,
                assocBindings,
                md.enumerationMappingsWithIncludes(),
                resolvedStores,
                ledger.facts(pp.surface()));
    }

    /**
     * The functions of {@code pp}'s sets and associations whose code is the user's Pure, each as
     * {@link #normalizeMapping} writes it (the compile route's check, {@link MappingExpansion#functionsOfPure}): an M2M set's, a
     * relation-function set's, an association's joined over Pure (a cross-store's, a model join's). Chosen by the
     * set's or the association's kind alone, a closed switch: a relational set, a union or an inheritance of sets,
     * and an association mapped through joins hold the relational language, which the compile route does not type
     * (legend-pure resolves its names and checks its structure, the record's work, and types none of it).
     */
    private static List<FunctionDefinition> checkedFunctions(ResolvedMapping pp, MappingLedger ledger) {
        ResolvedMapping md = pp.expansionView();
        Map<String, Long> mappingsPerClass = setsPerClass(md);
        List<FunctionDefinition> out = new ArrayList<>();
        for (ClassMapping cm : md.classMappings()) {
            boolean usersPure = switch (cm) {
                case ClassMapping.Pure p -> true;
                case ClassMapping.RelationFunction f -> true;
                case ClassMapping.Relational r -> false;
                case ClassMapping.Union u -> false;
                case ClassMapping.Inheritance i -> false;
            };
            if (!usersPure || pp.invalidReason(cm) != null) {
                continue;
            }
            out.add(synthesizeClassMapping(md, cm, setDiscriminated(mappingsPerClass, cm), ledger.mapped(), Map.of()));
        }
        List<AssociationMapping> associations = md.associationMappings();
        for (int position = 0; position < associations.size(); position++) {
            boolean usersPure = switch (associations.get(position)) {
                case AssociationMapping.Cross x -> true;
                case AssociationMapping.ModelJoin j -> true;
                case AssociationMapping.Relational r -> false;
            };
            if (!usersPure || pp.invalidAssociationReason(position) != null) {
                continue;
            }
            out.add(java.util.Objects.requireNonNull(
                    AssociationSynthesis.synthesizeAssociationMapping(md, position, ledger), "a function of its own"));
        }
        return out;
    }

    // ====================================================================
    // Door 3 — lift inline expression bindings in a clean-sheet mapping
    // ====================================================================

    /**
     * The clean-sheet door's Phase-E translation: every binding of the
     * pre-E surface ({@link CleanSheetMappingDefinition}) becomes a
     * COMPILED binding. Inline bodies lambda-lift into ordinary top-level
     * functions (appended to {@code lifted}) and stamp their source from
     * the lifted body's root; function-REF bindings keep the user's FQN
     * and stamp from the REFERENCED function's body (available here —
     * functions register at resolution time). Post-condition: the
     * compiled artifact carries function FQNs and STAMPED sources only
     * (CLEAN_SHEET_INVERSION §5.3 / §7.4; no Inline, no Undeclared).
     * Underivable sources THROW (door symmetry with the legacy
     * main-table wall), riding the per-element wall sink in tolerant
     * builds.
     */
    private static MappingDefinition cleanSheetToCanonical(
            CleanSheetMappingDefinition md,
            ModelBuilder model,
            List<FunctionDefinition> lifted) {
        List<MappingDefinition.ClassBinding> classBindings =
                new ArrayList<>(md.classBindings().size());
        for (CleanSheetMappingDefinition.ClassBinding cb : md.classBindings()) {
            String fnFqn;
            List<ValueSpecification> srcBody = null;
            if (cb.realization() instanceof Realization.Inline inl) {
                fnFqn = SynthFqn.mappingClass(md.qualifiedName(), cb.classFqn());
                lifted.add(liftClassInline(md, cb, inl, fnFqn));
                srcBody = inl.body();
            } else {
                fnFqn = ((Realization.Ref) cb.realization()).functionFqn();
            }
            if (cb.kind() == CleanSheetMappingDefinition.Kind.RELATIONAL) {
                // ref bindings stamp from the REFERENCED function's body
                // (functions register at resolution time) — construction-
                // time derivation, fetched only for the relational kind
                java.util.Set<String> seen = new java.util.HashSet<>();
                if (srcBody == null) {
                    srcBody = refBody(fnFqn, md.qualifiedName(),
                            cb.classFqn(), model);
                    seen.add(fnFqn);
                }
                // a FUNCTION-FORM binding declares no key text (no
                // ~distinct / ~groupBy / ~primaryKey): its key facts are
                // the body's — not stamped here (grow by witness)
                classBindings.add(new MappingDefinition.ClassBinding.Relational(
                        cb.classFqn(), cb.setId(), cb.extendsSetId(),
                        cb.root(), fnFqn, cb.primaryKeyColumns(),
                        MappingDefinition.ClassBinding.DeclaredKeys.NONE,
                        inlineRootSource(srcBody, model, md.qualifiedName(),
                                cb.classFqn(), seen),
                            List.of(), java.util.Map.of(), false));
            } else {
                classBindings.add(new MappingDefinition.ClassBinding.Pure(
                        cb.classFqn(), cb.setId(), cb.extendsSetId(),
                        cb.root(), fnFqn, cb.primaryKeyColumns(), List.of(), List.of(), false));
            }
        }
        List<MappingDefinition.AssociationBinding> assocBindings =
                new ArrayList<>(md.associationBindings().size());
        for (CleanSheetMappingDefinition.AssociationBinding ab : md.associationBindings()) {
            if (ab.realization() instanceof Realization.Inline inl) {
                String fnFqn = SynthFqn.mappingAssoc(md.qualifiedName(), ab.associationFqn());
                lifted.add(liftAssocInline(md, ab, inl, fnFqn, model));
                assocBindings.add(new MappingDefinition.AssociationBinding(
                        ab.associationFqn(), fnFqn, List.of()));
            } else {
                assocBindings.add(new MappingDefinition.AssociationBinding(
                        ab.associationFqn(),
                        ((Realization.Ref) ab.realization()).functionFqn(), List.of()));
            }
        }
        return new MappingDefinition(md.qualifiedName(), md.includes(),
                classBindings, assocBindings, md.enumerationMappings());
    }

    /** A function-REF binding's realizing body, fetched for the stamp —
     * construction-time derivation from the referenced function (never a
     * consumption-time walk). Loud when the function is unknown or
     * body-less. */
    private static List<ValueSpecification> refBody(String fnFqn,
            String mappingFqn, String classFqn, ModelBuilder model) {
        var fns = model.findFunction(fnFqn);
        for (var f : fns) {
            if (f instanceof FunctionDefinition fd) {
                return fd.statements();
            }
        }
        throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                "clean-sheet binding for '" + classFqn + "' references '"
                        + fnFqn + "' which is not a user function with a body;"
                        + " mapping=" + mappingFqn);
    }

    /** The DOOR-1 stamp: a clean-sheet inline binding's root table
     * reference, recognized at LIFT (the binding's construction moment)
     * by leftmost descent to the {@code #>{db.T}#} head the parser
     * emitted structurally (AppliedFunction "tableReference"). The
     * convergence tenet demands both doors produce the SAME binding
     * table, so this mirrors the legacy {@code relationalSourceOf}.
     * FOLLOWS user-function chains: a root that is a call to a
     * registered user function recurses into that function's body
     * (cycle-guarded) — a mapping may share its source through
     * arbitrarily chained functions and still stamp the Table the
     * chain bottoms out at. A chain that never reaches a store access
     * THROWS (user ruling 2026-08-30: no unknown variant; declare the
     * binding Pure or root it at a store access), riding the
     * per-element wall sink in tolerant builds. */
    private static MappingDefinition.RelationalSource
            inlineRootSource(List<ValueSpecification> body, ModelBuilder model,
                    String mappingFqn, String classFqn,
                    java.util.Set<String> seen) {
        ValueSpecification v = body.size() == 1 ? body.get(0) : null;
        while (v instanceof com.legend.protocol.spec.AppliedFunction af) {
            if ("tableReference".equals(af.function())) {
                break;
            }
            List<ValueSpecification> chained = userFunctionBody(af.function(), model);
            if (chained != null) {
                if (!seen.add(af.function())) {
                    throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                            "clean-sheet relational binding for '" + classFqn
                                    + "' has a CYCLIC source-function chain at '"
                                    + af.function() + "'; mapping=" + mappingFqn);
                }
                return inlineRootSource(chained, model, mappingFqn, classFqn, seen);
            }
            if (af.parameters().isEmpty()) {
                break;
            }
            v = af.parameters().get(0);
        }
        if (v instanceof com.legend.protocol.spec.AppliedFunction tr
                && "tableReference".equals(tr.function())
                && tr.parameters().size() == 2
                && tr.parameters().get(0)
                        instanceof com.legend.protocol.spec.PackageableElementPtr db
                && tr.parameters().get(1)
                        instanceof com.legend.protocol.spec.CString t) {
            return new MappingDefinition.RelationalSource(
                    db.fullPath(), t.value(), false, List.of());
        }
        throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                "clean-sheet relational binding for '" + classFqn
                        + "' has no derivable physical source (the body's root"
                        + " is neither a store access nor a user-function"
                        + " chain reaching one); declare the binding Pure or"
                        + " root it at #>{db.TABLE}#; mapping=" + mappingFqn);
    }

    /** The registered user function's body for a call root, else null
     * (natives/combinators like {@code map} resolve to nothing here —
     * user functions arrive FQN'd from name resolution). */
    private static @com.legend.base.Nullable List<ValueSpecification> userFunctionBody(
            String calleeFqn, ModelBuilder model) {
        for (var f : model.findFunction(calleeFqn)) {
            if (f instanceof FunctionDefinition fd) {
                return fd.statements();
            }
        }
        return null;
    }

    /**
     * A class inline body lifts to a param-less {@code (): Class[*]} function
     * whose body is the user's expression verbatim. Kind-agnostic: Relational
     * and Pure differ only in what the body starts from, which the lift never
     * inspects.
     */
    private static FunctionDefinition liftClassInline(CleanSheetMappingDefinition md,
                                                     CleanSheetMappingDefinition.ClassBinding cb,
                                                     Realization.Inline inl,
                                                     String fnFqn) {
        return new FunctionDefinition(
                fnFqn, List.of(), List.of(), List.of(),
                new TypeExpression.NameRef(cb.classFqn()),
                Multiplicity.Concrete.ZERO_MANY,
                com.legend.model.FunctionBody.of(inl.body()),
                List.of(), List.of())
                .withSynthesizedFrom(new FunctionDefinition.Synthesized(
                        SynthHat.CLASS, md.qualifiedName(), cb.classFqn()));
    }

    /**
     * An association inline body is a single {@code (source, target) -> Boolean}
     * lambda; it lifts to a two-parameter {@code Boolean[1]} predicate. The
     * param <em>names</em> come from the user's lambda; the param <em>types</em>
     * come from the association's two ends (looked up in the model), matching
     * the legacy predicate signature.
     */
    private static FunctionDefinition liftAssocInline(CleanSheetMappingDefinition md,
                                                     CleanSheetMappingDefinition.AssociationBinding ab,
                                                     Realization.Inline inl,
                                                     String fnFqn,
                                                     ModelBuilder model) {
        if (inl.body().size() != 1 || !(inl.body().get(0) instanceof LambdaFunction lam)) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE, 
                    "inline association predicate for '" + ab.associationFqn()
                  + "' must be a single (source, target) -> Boolean lambda; mapping="
                  + md.qualifiedName());
        }
        if (lam.parameters().size() != 2) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE, 
                    "inline association predicate for '" + ab.associationFqn()
                  + "' must take exactly 2 parameters (source, target); got "
                  + lam.parameters().size() + "; mapping=" + md.qualifiedName());
        }
        AssociationDefinition ad = model.findAssociation(ab.associationFqn())
                .orElseThrow(() -> new ModelException(LegendCompileException.Phase.NORMALIZE, 
                        "inline association predicate references unknown association '"
                      + ab.associationFqn() + "'; mapping=" + md.qualifiedName()));
        String classA = ad.property1().targetClassFqn();
        String classB = ad.property2().targetClassFqn();
        Variable p0 = lam.parameters().get(0);
        Variable p1 = lam.parameters().get(1);
        var paramA = new FunctionDefinition.ParameterDefinition(
                p0.name(), new TypeExpression.NameRef(classA), Multiplicity.Concrete.PURE_ONE);
        var paramB = new FunctionDefinition.ParameterDefinition(
                p1.name(), new TypeExpression.NameRef(classB), Multiplicity.Concrete.PURE_ONE);
        return new FunctionDefinition(
                fnFqn, List.of(), List.of(), List.of(paramA, paramB),
                new TypeExpression.NameRef("meta::pure::metamodel::type::Boolean"),
                Multiplicity.Concrete.PURE_ONE,
                com.legend.model.FunctionBody.of(lam.body()),
                List.of(), List.of())
                .withSynthesizedFrom(new FunctionDefinition.Synthesized(
                        SynthHat.ASSOC, md.qualifiedName(), ab.associationFqn()));
    }

    // ====================================================================
    // Pre-pass: flatten `extends [parentSetId]`  —  doc §5.2.3
    // ====================================================================




    // ====================================================================
    // Pre-pass: inject multi-hop association ends as class-typed Join PMs
    // ====================================================================

    static @com.legend.base.Nullable String nameRefOrNull(TypeExpression t) {
        return t instanceof TypeExpression.NameRef nr ? nr.name() : null;
    }

    // Lifted-function FQNs are owned by SynthFqn (the single naming authority,
    // docs/CLEAN_SHEET_INVERSION.md §3): SynthFqn.mappingClass / mappingAssoc.

    // ====================================================================
    // Class mapping synthesis (top-level dispatch)
    // ====================================================================

    /** A class mapping's provenance: the relational mapping language's translation where the mapping is a
     *  relational one (its columns, filters and joins compare by SQL's rule); Pure otherwise. */
    private static FunctionDefinition.Synthesized provenance(ClassMapping cm, FunctionDefinition.Synthesized from) {
        return cm instanceof ClassMapping.Relational ? from.ofRelationalLanguage() : from;
    }

    /** How many sets each class has in {@code md}, a mapping's expansion view. */
    static Map<String, Long> setsPerClass(ResolvedMapping md) {
        Map<String, Long> perClass = new HashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            perClass.merge(cm.className(), 1L, Long::sum);
        }
        return perClass;
    }

    /** Whether {@code cm} is written as a function of its own set, not its class's: its class has more sets than one
     *  ({@link #setsPerClass}) and it is not the root. The expansion and the compile check's functions name a set
     *  alike by it. */
    static boolean setDiscriminated(Map<String, Long> setsPerClass, ClassMapping cm) {
        return java.util.Objects.requireNonNull(setsPerClass.get(cm.className())) > 1 && !cm.root();
    }

    /** The path of the function {@link #synthesizeClassMapping} writes {@code cm} as, a set of the mapping
     *  {@code mappingFqn}: its class's, or its own set's where it is {@link #setDiscriminated}. */
    static String classFunctionFqn(String mappingFqn, ClassMapping cm, boolean setDiscriminated) {
        return setDiscriminated
                ? SynthFqn.mappingClassSet(mappingFqn, cm.className(), ResolvedMapping.idOf(cm))
                : SynthFqn.mappingClass(mappingFqn, cm.className());
    }

    /** The function of each relational set of {@code md} that another set of it extends, by the set's id. */
    private static Map<String, String> extended(ResolvedMapping md, Map<String, Long> setsPerClass) {
        Map<String, String> functions = new HashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            if (md.set(cm.extendsSetId()) instanceof ClassMapping.Relational parent && md.frame(parent) != null) {
                functions.computeIfAbsent(cm.extendsSetId(), id -> classFunctionFqn(md.qualifiedName(), parent,
                        setDiscriminated(setsPerClass, parent)));
            }
        }
        return functions;
    }

    /** What writes the function of a relational set. One that extends another is written after it ({@code after}), and
     *  one that others extend leaves them what its walk wrote. */
    private record SetWriter(ResolvedMapping md, ClassMapping.Relational set, Set<String> mapped,
            @com.legend.base.Nullable String after, boolean extended) implements com.legend.compiler.spec.BodyWriter {
        @Override public TypedSpec write(BodyBuilder b) {
            ResolvedSet resolved = resolvedOf(md, set);
            if (b.before() instanceof SetWalk.Written parent && parent.reads(resolved)) {
                if (extended) {
                    b.leave(parent);
                }
                return parent.of(resolved, b, md, mapped);
            }
            SetWalk.Written written = walkOf(b, md, set, mapped).run();
            if (extended) {
                b.leave(written);
            }
            return written.instances().all();
        }
    }

    /** The function {@code cm} is realized as; its body is what writes it. {@code extended}: the functions of the sets
     *  that others extend ({@link #extended(ResolvedMapping, Map)}). */
    static FunctionDefinition synthesizeClassMapping(ResolvedMapping md, ClassMapping cm, boolean setDiscriminated,
            Set<String> mapped, Map<String, String> extended) {
        com.legend.compiler.spec.BodyWriter body = switch (cm) {
            case ClassMapping.Pure pcm -> b -> synthM2M(b, md, pcm);
            case ClassMapping.Relational rcm -> new SetWriter(md, rcm, mapped,
                    rcm.extendsSetId() == null ? null : extended.get(rcm.extendsSetId()),
                    extended.containsKey(ResolvedMapping.idOf(rcm)));
            case ClassMapping.Union u -> b -> UnionSynthesis.synthUnion(b, md, u);
            case ClassMapping.Inheritance ih -> b -> UnionSynthesis.synthInheritance(b, md, ih, mapped);
            case ClassMapping.RelationFunction rf -> b -> synthRelationFunction(b, md, rf);
        };
        return classFunction(md, cm, setDiscriminated, body);
    }

    /** What the resolver asks of {@code cm}'s class, as the mapping's record knows it. */
    private static void recordFacts(ResolvedMapping md, ClassMapping cm, MappingLedger ledger) {
        switch (cm) {
            case ClassMapping.Relational rcm -> {
                Routes routes = resolvedOf(md, rcm).routes();
                if (routes.refusal() == null) {
                    routes.dropped().forEach((property, reason) -> ledger.poison(
                            new PoisonKey.ForClass(rcm.className()), "property '" + property + "' routes to " + reason
                                    + "; the property is dropped from this synthesis"));
                }
            }
            case ClassMapping.Union u -> UnionSynthesis.recordFacts(md, u, ledger);
            case ClassMapping.Inheritance ih -> UnionSynthesis.recordFacts(md, ih, ledger);
            case ClassMapping.Pure pure -> { }
            case ClassMapping.RelationFunction relation -> { }
        }
    }

    /** The binding of {@code cm}, realized by its own set's function where {@code ofItsOwn} and its class's where not. */
    private static MappingDefinition.ClassBinding binding(ResolvedMapping md, ClassMapping cm, boolean ofItsOwn,
            Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys,
            List<MappingDefinition.ClassBinding.AggregateViewFacts> views) {
        String function = classFunctionFqn(md.qualifiedName(), cm, ofItsOwn);
        boolean root = !ofItsOwn && cm.root();
        return switch (cm) {
            case ClassMapping.Relational rcm -> new MappingDefinition.ClassBinding.Relational(rcm.className(),
                    rcm.setId(), rcm.extendsSetId(), root, function, declaredPrimaryKeyColumns(rcm),
                    declaredKeys.getOrDefault(SetKeyFacts.setKey(rcm),
                            MappingDefinition.ClassBinding.DeclaredKeys.NONE),
                    relationalSourceOf(md, rcm), views, propertyPinsOf(rcm),
                    throughBinding(rcm.propertyMappings()));
            case ClassMapping.Union u -> new MappingDefinition.ClassBinding.Operation(u.className(), u.setId(),
                    u.extendsSetId(), root, function, declaredPrimaryKeyColumns(u), false, md.members(u).ids(),
                    u.merge());
            case ClassMapping.Inheritance ih -> new MappingDefinition.ClassBinding.Operation(ih.className(),
                    ih.setId(), ih.extendsSetId(), root, function, declaredPrimaryKeyColumns(ih), true,
                    md.members(ih).ids(), false);
            case ClassMapping.Pure pcm -> new MappingDefinition.ClassBinding.Pure(pcm.className(), pcm.setId(),
                    pcm.extendsSetId(), root, function, declaredPrimaryKeyColumns(pcm), mappedAgain(pcm, md),
                    md.taken(pcm), false);
            case ClassMapping.RelationFunction rf -> new MappingDefinition.ClassBinding.Pure(rf.className(),
                    rf.setId(), rf.extendsSetId(), root, function, declaredPrimaryKeyColumns(rf), mappedAgain(rf, md),
                    md.taken(rf), columnsThroughBinding(rf.columns()));
        };
    }

    private static FunctionDefinition classFunction(ResolvedMapping md, ClassMapping cm, boolean setDiscriminated,
            com.legend.model.FunctionBody body) {
        return new FunctionDefinition(
                classFunctionFqn(md.qualifiedName(), cm, setDiscriminated),
                List.of(), List.of(), List.of(),
                new TypeExpression.NameRef(cm.className()),
                Multiplicity.Concrete.ZERO_MANY,
                body,
                List.of(), List.of())
                .withSynthesizedFrom(provenance(cm, new FunctionDefinition.Synthesized(
                        SynthHat.CLASS, md.qualifiedName(), cm.className())));
    }

    /**
     * Relation({@code ~func}) class mapping: the class's extent is the
     * RELATION the referenced zero-arg function returns; property bindings
     * read its columns by name. The function's single body expression
     * β-inlines as the pipeline (it is zero-arg by grammar), then the
     * standard map terminal projects the constructor:
     * {@code <fn body> -> map(row | ^Class(prop = $row.COL, ...))}.
     * A property of the set alone ({@code +key}) is a local of the
     * constructor, for an association's condition to read.
     */
    private static TypedSpec synthRelationFunction(BodyBuilder b, ResolvedMapping md, ClassMapping.RelationFunction rf) {
        ResolvedRelation resolved = md.resolved(rf);
        TypedSpec rows = java.util.Objects.requireNonNull(resolved.rows().get()).read(b);
        com.legend.compiler.spec.RelationLines rule = b.relationLines(md.qualifiedName());
        return b.map(rows, RELATION_ROW, row -> relationInstance(b, resolved.block(), row, md, rule));
    }

    /** The name a line's expression reads a relation-function set's row by. */
    static final String RELATION_ROW = "src";

    /** The instance the lines of {@code block} make over {@code row}: an embedded block is an inner instance over
     *  the same row, an Inline line the sibling set's in its place. */
    private static TypedSpec relationInstance(BodyBuilder b, ResolvedRelation.Block block, TypedSpec row,
            ResolvedMapping md, com.legend.compiler.spec.@com.legend.base.Nullable RelationLines rule) {
        Map<String, BodyBuilder.Field> fields = new LinkedHashMap<>();
        for (ResolvedRelation.Line line : block.lines()) {
            ClassMapping.RelationFunction.Col c = line.written();
            String property = c.property();
            switch (line) {
                case ResolvedRelation.Returning returning -> fields.put(property, b.refused(property, false,
                        new UnsupportedMappingException("Relation set's Inline '" + property + "' returns to set '"
                                + c.inlineSetId() + "', which is being spliced; mapping=" + md.qualifiedName())));
                case ResolvedRelation.Spliced spliced -> fields.put(property, b.field(property, false,
                        spliced.stored().get(), () -> relationInstance(b, spliced.block(), row, md, null)));
                case ResolvedRelation.Embedded embedded -> fields.put(property, b.field(property, false,
                        embedded.stored().get(), () -> relationInstance(b, embedded.block(), row, md, rule)));
                case ResolvedRelation.Value value -> {
                    BoundDocument.Shape document = value.document() == null ? null : value.document().get();
                    // a line whose Binding is not read yet is left out of the instance: a query that reads it is refused
                    if (value.document() == null || document != null) {
                        fields.put(property, relationField(b, value, document, row, rule));
                    } else if (rule != null) {
                        rule.leftOut(property, java.util.Objects.requireNonNull(value.unread()).get(),
                                () -> relationRead(b, c, row));
                    }
                }
            }
        }
        return b.instance(block.className(), fields.values());
    }

    /** What a column or an expression line of a Relation set, over {@code row}, gives its property, through its
     *  {@code document} where it has one. */
    private static BodyBuilder.Field relationField(BodyBuilder b, ResolvedRelation.Value value,
            BoundDocument.@com.legend.base.Nullable Shape document, TypedSpec row,
            com.legend.compiler.spec.@com.legend.base.Nullable RelationLines rule) {
        ClassMapping.RelationFunction.Col c = value.written();
        ClassDefinition.PropertyDefinition stored = value.stored().get();
        ValueSpecification expression = c.expr();
        EnumerationMapping enumeration = value.enumeration();
        boolean truths = expression != null && truth(stored) && holdsTruths(expression);
        if (expression != null && !truths && enumeration == null && document == null) {
            BodyBuilder.Field field = b.fieldAsWritten(c.property(), c.local(), stored, expression, row);
            if (rule != null && stored != null && field.asItIs() != null) {
                rule.reads(c.property(), stored.multiplicity(), field.asItIs());
            }
            return field;
        }
        return b.field(c.property(), c.local(), stored, () -> {
            TypedSpec read = truths ? truths(b, java.util.Objects.requireNonNull(expression), row)
                    : relationRead(b, c, row);
            if (rule != null && stored != null) {
                rule.reads(c.property(), stored.multiplicity(), read);
            }
            if (enumeration != null) {
                read = decode(b, enumeration, read, null);
            }
            return document == null ? read : BoundDocument.instance(b, document, read);
        });
    }

    /** What the line {@code c} of a Relation set reads of {@code row}: its column, or its expression. */
    private static TypedSpec relationRead(BodyBuilder b, ClassMapping.RelationFunction.Col c, TypedSpec row) {
        return c.expr() != null ? b.written(c.expr(), row)
                : b.read(row, java.util.Objects.requireNonNull(c.column(), "column read on an embedded ~func col"));
    }


    // ====================================================================
    // M2M (ClassMapping.Pure)  —  doc §5.5
    // ====================================================================

    private static TypedSpec synthM2M(BodyBuilder b, ResolvedMapping md, ClassMapping.Pure pcm) {
        // Source: SourceClass.all() — emitted as getAll(SourceClass).
        String srcFqn = pcm.sourceClass();
        if (srcFqn == null) {
            // A Pure mapping with no ~src is legal to WRITE and legal to
            // compile (engine leaves _srcClass null), but the M2M
            // pipeline is "every instance of the source, mapped" — with
            // no source there is no extent to iterate, so there is
            // nothing this could execute. Refuse where the meaning runs
            // out, not where the syntax does: when a query needs it (the
            // normalizer on demand, 2026-12-16: legend-engine compiles the
            // model, so lite's compile does too)
            throw new UnsupportedMappingException(
                    "Pure class mapping for '" + pcm.className()
                    + "' in mapping '" + md.qualifiedName()
                    + "' declares no ~src, so it has no source extent to"
                    + " map from — such a mapping can be compiled and"
                    + " analysed but cannot produce rows");
        }
        TypedSpec source = b.extent(srcFqn);
        ValueSpecification filter = pcm.filter();
        if (filter != null) {
            source = b.filter(source, "src", row -> b.written(filter, row));
        }
        return b.map(source, "src", row -> b.instance(pcm.className(), m2mFields(b, md, pcm, row).values()));
    }

    /** The fields of a Pure set's instance over {@code row}, which its lines' expressions read as {@code $src}. */
    private static Map<String, BodyBuilder.Field> m2mFields(BodyBuilder b, ResolvedMapping md, ClassMapping.Pure pcm,
            TypedSpec row) {
        Map<String, BodyBuilder.Field> fields = new LinkedHashMap<>();
        ResolvedPure resolved = md.resolved(pcm);
        for (ResolvedPure.Line line : resolved.lines()) {
            ClassMapping.Pure.PropertyBinding pb = line.written();
            switch (line) {
                case ResolvedPure.Local local -> fields.put(pb.propertyName(),
                        M2mRouteGuards.localField(b, pb, resolved.target(), md, local.collides(), row));
                // it makes an instance of each of its values, so it says how many the set has
                case ResolvedPure.Explosion explosion -> throw new UnsupportedMappingException(
                        CatalogFeature.M2M_TRANSFORM_OVER_TO_MANY, "M2M explosion '" + pb.propertyName() + "*' is a"
                      + " roadmap feature (index-aligned zip fan-out \u2014 one"
                      + " target instance per source element); mapping="
                      + md.qualifiedName());
                // a name an earlier line made a gap stays one
                case ResolvedPure.Value value -> fields.merge(value.key(), m2mField(b, value, pcm.className(), md, row),
                        (held, next) -> held.refused() ? held : next);
            }
        }
        for (String name : resolved.taken()) {
            fields.put(name, b.field(name, false, null, () -> b.read(row, name)));
        }
        return fields;
    }

    /** The properties a set maps by more than one line, of a Pure set. */
    private static List<String> mappedAgain(ClassMapping cm, ResolvedMapping md) {
        return cm instanceof ClassMapping.Pure pcm ? md.resolved(pcm).mappedAgain() : List.of();
    }

    /** The class an M2M binding's value constructs: the property's declared class (the base property's for the
     *  synthetic milestoned {@code <p>AllVersions} sweep), null when the property is not class-typed. */
    static @com.legend.base.Nullable String m2mTargetClass(ClassMapping.Pure.PropertyBinding pb,
            @com.legend.base.Nullable ClassDefinition tgt, ModelBuilder model) {
        if (tgt == null) return null;
        TypeExpression propType = model.knowledge().propertyType(tgt, pb.propertyName());
        if (propType == null && pb.propertyName().endsWith(MilestoningFacts.EDGE_POINT)) {
            propType = model.knowledge().propertyType(tgt, pb.propertyName().substring(0,
                    pb.propertyName().length() - MilestoningFacts.EDGE_POINT.length()));
        }
        if (!(propType instanceof TypeExpression.NameRef nr)) return null;
        return model.knowledge().hierarchyClass(nr.name()).isEmpty() ? null : nr.name();
    }

    /** A property's enumeration transform, Pure's {@code toDomainValue} of each value it is given: one the enumeration
     *  mapping does not list raises, where a column's answers nothing. */
    private static TypedSpec m2mEnumeration(BodyBuilder b, ClassMapping.Pure.PropertyBinding pb, String ownerClassFqn,
            EnumerationMapping em, TypedSpec row) {
        if (em.valueMappings().isEmpty()) {
            throw new UnsupportedMappingException(CatalogFeature.M2M_ENUMERATION, "property '"
                    + pb.propertyName() + "' of '" + ownerClassFqn + "' is given through enumeration mapping '"
                    + pb.enumMappingId() + "', which lists no value");
        }
        return b.map(b.written(pb.expression(), row), "given", given -> decode(b, em, given,
                "Unmapped value: enumeration mapping '" + pb.enumMappingId()
                        + "' does not list a value that property '" + pb.propertyName() + "' is given"));
    }

    /** What a line of a Pure set of {@code owner} gives its property. */
    private static BodyBuilder.Field m2mField(BodyBuilder b, ResolvedPure.Value line, String owner, ResolvedMapping md,
            TypedSpec row) {
        ClassMapping.Pure.PropertyBinding pb = line.written();
        EnumerationMapping decode = line.decode();
        if (decode != null) {
            return b.field(line.key(), false, null, () -> m2mEnumeration(b, pb, owner, decode, row));
        }
        String innerFqn = line.valueClass();
        String setId = innerFqn == null ? null : M2mRouteGuards.handedTo(pb, innerFqn);
        // a primitive value, or an object no set takes: the value as written, passed through (the typer checks its
        // type against the property's)
        return setId == null || !md.writes(setId) ? b.fieldAsWritten(line.key(), false, null, pb.expression(), row)
                : b.field(line.key(), false, null, () -> handed(b, pb, java.util.Objects.requireNonNull(innerFqn),
                        setId, md, row));
    }

    /** The value of {@code pb}, a line of a property of the class {@code innerFqn}, handed to the set {@code setId}. */
    private static TypedSpec handed(BodyBuilder b, ClassMapping.Pure.PropertyBinding pb, String innerFqn, String setId,
            ResolvedMapping md, TypedSpec row) {
        // No recursion happens here (the cast DEFERS the child to the graph),
        // so there is nothing to guard: the old class-keyed "cycle" check
        // could only trip on the OWNING class and rejected the legal
        // self-reference `Person.manager: Person` (audit 2026-09-15 P0-3);
        // the ~src-chain cycle is the pre-pass's detectM2MCycles.
        // the facts the type-checker checks the value by where it types the cast (one pass: no later walk); none for a
        // set lite's model does not keep (a merge Operation), its own gap
        ClassMapping set = md.set(setId);
        List<String> sources = new ArrayList<>();
        M2mTypings.sourceClasses(set, md, sources, new java.util.HashSet<>());
        return b.handed(b.written(pb.expression(), row), set == null ? innerFqn : set.className(), setId,
                md.qualifiedName(), pb.propertyName(), sources, set instanceof ClassMapping.Union);
    }

    /** Column names of {@code table} referenced anywhere in the condition. */
    static void collectColumnsOfTable(RelationalOperation cond,
            String table, Set<String> out) {
        switch (cond) {
            case RelationalOperation.ColumnRef c -> {
                if (table.equals(c.table())) {
                    out.add(c.column());
                }
            }
            case RelationalOperation.Comparison c -> {
                collectColumnsOfTable(c.left(), table, out);
                collectColumnsOfTable(c.right(), table, out);
            }
            case RelationalOperation.BooleanOp b -> {
                collectColumnsOfTable(b.left(), table, out);
                collectColumnsOfTable(b.right(), table, out);
            }
            case RelationalOperation.Group g ->
                    collectColumnsOfTable(g.inner(), table, out);
            case RelationalOperation.IsNull n ->
                    collectColumnsOfTable(n.operand(), table, out);
            case RelationalOperation.IsNotNull n ->
                    collectColumnsOfTable(n.operand(), table, out);
            case RelationalOperation.FunctionCall f ->
                    f.args().forEach(x -> collectColumnsOfTable(x, table, out));
            default -> {
            }
        }
    }

    /** Column names read through the {@code {target}} placeholder — the
     * DESTINATION side of a self-join hop ({@code OneTable.ID =
     * {target}.personId}). Inbound union-route keys live on this side for
     * self-join members; a plain table-named collect can't see them. */
    static void collectTargetColumns(RelationalOperation cond, Set<String> out) {
        switch (cond) {
            case RelationalOperation.TargetColumnRef t -> out.add(t.column());
            case RelationalOperation.Comparison c -> {
                collectTargetColumns(c.left(), out);
                collectTargetColumns(c.right(), out);
            }
            case RelationalOperation.BooleanOp b -> {
                collectTargetColumns(b.left(), out);
                collectTargetColumns(b.right(), out);
            }
            case RelationalOperation.Group g ->
                    collectTargetColumns(g.inner(), out);
            case RelationalOperation.IsNull n ->
                    collectTargetColumns(n.operand(), out);
            case RelationalOperation.IsNotNull n ->
                    collectTargetColumns(n.operand(), out);
            case RelationalOperation.FunctionCall f ->
                    f.args().forEach(x -> collectTargetColumns(x, out));
            default -> {
            }
        }
    }



    /** The declared multiplicity of {@code prop} on {@code owner} (chain walk). */

    /** The body of the function of {@code rcm}, a table's or a view's set. */
    static TypedSpec synthRelational(BodyBuilder b, ResolvedMapping md, ClassMapping.Relational rcm,
            Set<String> mapped) {
        return walkOf(b, md, rcm, mapped).run().instances().all();
    }

    private static SetWalk walkOf(BodyBuilder b, ResolvedMapping md, ClassMapping.Relational rcm,
            Set<String> mapped) {
        ResolvedSet resolved = resolvedOf(md, rcm);
        StoreRelation main = resolved.main();
        if (main == null) {
            throw new UnsupportedMappingException(
                    "Relational mapping without ~mainTable or an"
                  + " inferable column binding; class="
                  + rcm.className() + ", mapping=" + md.qualifiedName()
                  + ". See docs/MAPPING_LEGACY_TO_FUNCTION.md §5.2.3.");
        }
        if (rcm.mainTable() == null) {
            rcm = new ClassMapping.Relational(rcm.className(), rcm.setId(),
                    rcm.extendsSetId(), rcm.root(), main.named(), rcm.filter(),
                    rcm.distinct(), rcm.groupBy(), rcm.primaryKey(),
                    rcm.propertyMappings(), rcm.propertyTargetSets(), rcm.aggregation());
        }
        ResolvedSet written = resolved.over(rcm);
        DatabaseDefinition.ViewDefinition view = main.view();
        // a view reached as a relation is an IDENTITY-CARRYING FRAME: a row-defining subselect as the pipeline's
        // source (its ~filter / ~groupBy / ~distinct inside), as the engine's ViewSelectSQLQuery extends TABLE: a
        // view never flattens. Every reference the set makes to the view's root table resolves to the declared
        // column that carries it, loud when none does
        return new SetWalk(b, view == null ? written
                : written.through(new ViewRelation.Frame(view, main.named().table(), md)), md, mapped);
    }

    /** A relational set whose function is written, as the mapping's record resolved it. */
    private static ResolvedSet resolvedOf(ResolvedMapping md, ClassMapping.Relational rcm) {
        return java.util.Objects.requireNonNull(md.resolved(rcm), "a set the mapping's record resolved");
    }

    /** The {@code ClassBinding} STAMP for a relational set, from the resolution its function is written from;
     * consumers read it verbatim (the {@code RelationalSource} razor). None for a set whose table lite cannot
     * infer: its function says so where a query needs it. */
    static MappingDefinition.@com.legend.base.Nullable RelationalSource
            relationalSourceOf(ResolvedMapping md, ClassMapping.Relational rcm) {
        var main = resolvedOf(md, rcm).main();
        if (main == null) {
            return null;
        }
        List<MappingDefinition.EnumColumn> ecs = new ArrayList<>();
        for (var pm : rcm.propertyMappings()) {
            if (pm instanceof PropertyMapping.EnumeratedColumn ec
                    && ec.enumMappingId() != null) {
                ecs.add(new MappingDefinition.EnumColumn(
                        ec.table(), ec.column(), ec.enumMappingId()));
            }
        }
        return new MappingDefinition.RelationalSource(main.db(), main.named().table(), rcm.aggregationAwareMain(),
                ecs);
    }

    /** The table a set's columns name as its main table, or why they name none; both null where no line reads a
     *  column directly. */
    record Inferred(LegacyMappingDefinition.@com.legend.base.Nullable TableReference table,
            @com.legend.base.Nullable ModelException refusal) {
    }

    /**
     * The engine's inferred main table when {@code ~mainTable} is absent: every property mapping's DIRECT (non-join)
     * table must agree on ONE table (RelationalCompilerExtension collects all aliases and errors on more than one
     * distinct table, "Please specify a main table"). {@code model}, where given, tells whether one table's name
     * under two databases is ONE table, which a database includes from another (upstream's inconsistent databases),
     * or two tables, each database declaring its own (upstream's two tables: no main table), as legend-pure's
     * RelationalInstanceSetImplementationProcessor collects table OBJECTS, then databases.
     */
    static Inferred mainTableByColumns(ClassMapping.Relational rcm, @com.legend.base.Nullable ModelBuilder model) {
        List<LegacyMappingDefinition.TableReference> refs = new ArrayList<>();
        for (PropertyMapping pm : rcm.propertyMappings()) {
            collectMainTables(pm, refs);
        }
        // the DATABASE is part of table identity: [db1]T and [db2]T are
        // different tables — table-name-only dedup would silently pick
        // refs.get(0)'s database. Null (scope-block) refs inherit the
        // explicit one, so only NON-NULL databases enter the check.
        // the TABLES first, then the databases, as legend-pure's RelationalInstanceSetImplementationProcessor and
        // legend-engine's RelationalCompilerExtension decide (the BE audit 3's M5, 2026-11-21): two tables name no main
        // table; one table's name under two databases is upstream's inconsistent definitions where it is one table, one
        // database including it from another, and two tables where each database declares its own (told by the model,
        // below; a probe without one says inconsistent databases)
        Set<String> names = new LinkedHashSet<>();
        refs.forEach(r -> names.add(canonicalTable(r.table())));
        if (names.size() > 1) {
            return new Inferred(null, new ModelException(LegendCompileException.Phase.NORMALIZE,
                    com.legend.error.CompileKind.MAIN_TABLE_UNNAMED,
                    java.util.List.of(com.legend.protocol.Protocol.splitFqn(rcm.className())[1], names.toString())));
        }
        Set<String> dbs = new LinkedHashSet<>();
        refs.forEach(r -> {
            if (r.database() != null) {
                dbs.add(r.database());
            }
        });
        if (dbs.size() > 1 && model != null) {
            // the tables the references reach, by identity: an included table is its database's one object
            Set<DatabaseDefinition.TableDefinition> tables =
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (LegacyMappingDefinition.TableReference r : refs) {
                if (r.database() != null) {
                    model.findTableDefinition(r.database(), r.table()).ifPresent(tables::add);
                }
            }
            if (tables.size() > 1) {
                // the record's second value the tables as found, each under its database (the BE audit 6's N-3: the
                // name alone, "[T]", said one table for two)
                Set<String> found = new LinkedHashSet<>();
                refs.forEach(r -> found.add("[" + r.database() + "]" + canonicalTable(r.table())));
                return new Inferred(null, new ModelException(LegendCompileException.Phase.NORMALIZE,
                        com.legend.error.CompileKind.MAIN_TABLE_UNNAMED,
                        java.util.List.of(com.legend.protocol.Protocol.splitFqn(rcm.className())[1],
                                found.toString())));
            }
        }
        if (dbs.size() > 1) {
            return new Inferred(null, new ModelException(LegendCompileException.Phase.NORMALIZE,
                    com.legend.error.CompileKind.MAIN_TABLE_DATABASES_INCONSISTENT,
                    java.util.List.of(com.legend.protocol.Protocol.splitFqn(rcm.className())[1], dbs.toString())));
        }
        if (refs.isEmpty()) {
            return new Inferred(null, null);
        }
        // return the CANONICAL name: scope([db]default.personTable) columns
        // record 'default.personTable' while join conditions and the store
        // lookup say 'personTable' — the default-schema prefix is spelling,
        // not identity
        LegacyMappingDefinition.TableReference first = refs.get(0);
        return new Inferred(new LegacyMappingDefinition.TableReference(first.database(),
                canonicalTable(first.table())), null);
    }

    /** 'default.T' and 'T' are the same table — the default-schema prefix
     * is spelling, not identity. THE one canonicalization site (audit 15:
     * RelOpTranslator spelled it independently). */
    static String canonicalTable(String table) {
        return com.legend.compiler.KnowledgeLayer.canonicalTable(table);
    }

    /**
     * Whether both upstreams find no table to take {@code rcm}'s main table from, where it names none, so both refuse
     * the set when they compile the mapping ("Can't find the main table for class ... Please specify a main table using
     * the ~mainTable directive"), unless it extends another. legend-engine's RelationalCompilerExtension takes the tables
     * of the class mapping's alias map: every column a property mapping reads directly, in an expression's arguments,
     * an enumerated one's, a local property's and an embedded block's own property mappings among them; a join
     * navigation's terminal is read with an alias map of its own, as are the primary key and {@code ~groupBy}
     * (HelperRelationalBuilder.processRelationalClassMapping, processRelationalOperationElement). legend-pure's
     * RelationalInstanceSetImplementationProcessor finds a part of those (a join navigation clears what its property
     * mapping collected before it), so where legend-engine finds none, legend-pure finds none either. False on a shape
     * this reading is not certain of (an array, a lambda, a {@code {target}}): the record refuses only where both surely
     * do (the third audit of PR #323, M1, 2026-12-17: legend-pure's reading alone refused a set legend-engine compiles,
     * one whose only direct column an enumerated expression reads).
     */
    static boolean upstreamsFindNoTable(ClassMapping.Relational rcm) {
        for (PropertyMapping pm : rcm.propertyMappings()) {
            if (!readsNoColumnDirectly(pm)) {
                return false;
            }
        }
        return true;
    }

    /** Whether {@code pm} reads no column directly, as legend-engine's alias map collects them; false where the reading
     *  is not certain. */
    private static boolean readsNoColumnDirectly(PropertyMapping pm) {
        return switch (pm) {
            case PropertyMapping.Column ignored -> false;
            case PropertyMapping.EnumeratedColumn ignored -> false;
            case PropertyMapping.Embedded emb -> readNoColumnDirectly(emb.propertyMappings());
            // the embedded block's own property mappings, and its join, which reads none directly
            case PropertyMapping.OtherwiseEmbedded oe ->
                    readNoColumnDirectly(oe.embedded()) && readsNoColumnDirectly(oe.fallback());
            case PropertyMapping.InlineEmbedded ignored -> true;
            case PropertyMapping.Join ignored -> true;
            case PropertyMapping.JoinTerminalColumn ignored -> true;
            case PropertyMapping.Expression ex -> readsNoColumnDirectly(ex.expression());
            case PropertyMapping.EnumeratedExpression ee -> readsNoColumnDirectly(ee.expression());
            case PropertyMapping.LocalProperty lp -> readsNoColumnDirectly(lp.body());
        };
    }

    private static boolean readNoColumnDirectly(List<PropertyMapping> pms) {
        for (PropertyMapping inner : pms) {
            if (!readsNoColumnDirectly(inner)) {
                return false;
            }
        }
        return true;
    }

    /** Whether {@code op} reads no column outside its join navigations; false where the reading is not certain. */
    private static boolean readsNoColumnDirectly(RelationalOperation op) {
        return switch (op) {
            case RelationalOperation.ColumnRef ignored -> false;
            case RelationalOperation.Literal ignored -> true;
            // its terminal is read with an alias map of its own
            case RelationalOperation.JoinNavigation ignored -> true;
            case RelationalOperation.FunctionCall fc -> {
                for (RelationalOperation a : fc.args()) {
                    if (!readsNoColumnDirectly(a)) {
                        yield false;
                    }
                }
                yield true;
            }
            case RelationalOperation.Comparison c -> readsNoColumnDirectly(c.left()) && readsNoColumnDirectly(c.right());
            case RelationalOperation.BooleanOp b -> readsNoColumnDirectly(b.left()) && readsNoColumnDirectly(b.right());
            case RelationalOperation.IsNull n -> readsNoColumnDirectly(n.operand());
            case RelationalOperation.IsNotNull n -> readsNoColumnDirectly(n.operand());
            case RelationalOperation.Group g -> readsNoColumnDirectly(g.inner());
            case RelationalOperation.ArrayLiteral ignored -> false;
            case RelationalOperation.Lambda ignored -> false;
            case RelationalOperation.LambdaParam ignored -> false;
            case RelationalOperation.TargetColumnRef ignored -> false;
        };
    }

    private static void collectMainTables(PropertyMapping pm,
            List<LegacyMappingDefinition.TableReference> sink) {
        switch (pm) {
            case PropertyMapping.Column c ->
                    sink.add(new LegacyMappingDefinition.TableReference(c.database(), c.table()));
            case PropertyMapping.EnumeratedColumn ec ->
                    sink.add(new LegacyMappingDefinition.TableReference(ec.database(), ec.table()));
            case PropertyMapping.Embedded emb ->
                    emb.propertyMappings().forEach(inner -> collectMainTables(inner, sink));
            case PropertyMapping.LocalProperty lp -> collectMainTables(lp.body(), sink);
            // a computed column's DIRECT column references count; a join
            // navigation inside it contributes nothing (collectExprTables) —
            // the engine's alias map (HelperRelationalBuilder.java:1172) takes
            // every direct TableAliasColumn and processes a join's terminal
            // with a fresh map (:1182)
            case PropertyMapping.Expression ex -> collectExprTables(ex.expression(), sink);
            // DELIBERATE non-contributors (audit 15: exhaustive, no default —
            // a new PM kind must state its main-table stance here): joins
            // and join terminals reference OTHER tables; an inline embedded
            // carries no direct column; an enum expression's direct columns
            // legend-engine counts and lite's inference does not read yet, a
            // gap (the third audit of PR #323, 2026-12-17), where the record
            // refuses nothing (upstreamsFindNoTable)
            case PropertyMapping.Join ignored -> { }
            case PropertyMapping.JoinTerminalColumn ignored -> { }
            case PropertyMapping.EnumeratedExpression ignored -> { }
            case PropertyMapping.InlineEmbedded ignored -> { }
            // an otherwise-embedded block's own property mappings read the
            // owner's row exactly like a plain embedded block (the engine
            // processes both with the class mapping's alias map)
            case PropertyMapping.OtherwiseEmbedded oe ->
                    oe.embedded().forEach(inner -> collectMainTables(inner, sink));
        }
    }

    private static void collectExprTables(RelationalOperation op,
            List<LegacyMappingDefinition.TableReference> sink) {
        if (op instanceof RelationalOperation.ColumnRef cr
                && cr.databaseName() != null && !cr.databaseName().isEmpty()) {
            sink.add(new LegacyMappingDefinition.TableReference(cr.databaseName(), cr.table()));
            return;
        }
        switch (op) {
            case RelationalOperation.FunctionCall fc ->
                    fc.args().forEach(a -> collectExprTables(a, sink));
            case RelationalOperation.Comparison c -> {
                collectExprTables(c.left(), sink);
                collectExprTables(c.right(), sink);
            }
            case RelationalOperation.BooleanOp b -> {
                collectExprTables(b.left(), sink);
                collectExprTables(b.right(), sink);
            }
            case RelationalOperation.IsNull n ->
                    collectExprTables(n.operand(), sink);
            case RelationalOperation.IsNotNull n ->
                    collectExprTables(n.operand(), sink);
            case RelationalOperation.Group g ->
                    collectExprTables(g.inner(), sink);
            case RelationalOperation.ArrayLiteral a ->
                    a.elements().forEach(e -> collectExprTables(e, sink));
            case RelationalOperation.Lambda lam -> collectExprTables(lam.body(), sink);
            case RelationalOperation.LambdaParam ignored -> { }
            // DELIBERATE non-contributors (audit 15: exhaustive, no default):
            // literals/type refs carry no table; a bare/target column ref
            // without a database qualifier cannot name one; join navigations
            // reference OTHER tables by construction.
            case RelationalOperation.ColumnRef ignored -> { }
            case RelationalOperation.TargetColumnRef ignored -> { }
            case RelationalOperation.Literal ignored -> { }
            case RelationalOperation.JoinNavigation ignored -> { }
        }
    }

    // ====================================================================
    // View-backed mapping  —  doc §5.3.7
    // ====================================================================

    // ====================================================================
    // Table-backed mapping  —  the main pipeline synthesis
    // ====================================================================

    /** The walk's {@code ~distinct} step, into its pipeline. {@code joinKeys}, {@code lineSlots}: the lines' own
     *  joins, the main table's columns they start from and their slots: a join only an expression or the filter
     *  reads gives the distinct neither. */
    static void applyDistinct(Pipeline p, ClassMapping.Relational rcm, Set<String> joinKeys, Set<String> lineSlots,
            List<ResolvedSet.Line> lines, ResolvedMapping md) {
        // ~primaryKey is intentionally NOT lowered into the realizing
        // function. In the engine it is object-identity metadata used at
        // graph-fetch time (PK columns/getters to correlate rows to objects
        // and dedup/merge object graphs), never a row-level DISTINCT in the
        // query (HelperRelationalBuilder.processRelationalClassMapping /
        // processRelationalPrimaryKey). lite has no graph-fetch consumer yet,
        // so ~primaryKey is parsed (rcm.primaryKey()) but currently a no-op
        // here. Lowering it to a `distinct`/`distinctBy` step would diverge
        // from engine semantics; see docs/MAPPING_LEGACY_TO_FUNCTION.md §5.3.6.

        // Apply ~distinct. Engine semantics: DISTINCT over the MAPPED
        // columns, not the raw physical row (the table's unmapped PK would
        // defeat the dedup) — the source narrows to a select of exactly the
        // columns the PMs consume. Only for plain column/expression PMs on
        // the main table; slot-carrying distinct mappings stay the
        // H3-pending wall downstream.
        if (rcm.distinct()) {
            BodyBuilder b = p.b;
            List<Computed> values = new ArrayList<>();
            Set<String> mappedCols = new LinkedHashSet<>();
            // which form the distinct takes is one fact, what it lists another: a plain select of the columns only
            // where the pipeline carries no slot at all, a filter's or a value's among them (a select above a slot is
            // refused downstream); the list names the lines' own slots alone
            boolean plainColumns = p.aliasToTargetTable.isEmpty();
            Map<String, String> keys = p.groupKeys;
            if (keys != null) {
                // the grouped row holds each line's value under its property's name, and a join's key under its
                // key's: a key that is no group's key is no column of it
                for (String key : joinKeys) {
                    String column = keys.get(key);
                    if (column != null) {
                        mappedCols.add(column);
                    }
                }
                for (PropertyMapping pm : rcm.propertyMappings()) {
                    if (!(pm instanceof PropertyMapping.Join)) {
                        mappedCols.add(pm.propertyName());
                    }
                }
            } else {
                // a line that computes its value is distinct by the value, not by the columns it is computed from: the
                // values are computed beneath the distinct, and the constructor reads them back
                computed(rcm.propertyMappings(), lines, values);
                mappedCols.addAll(joinKeys);
                plainColumns &= collectMappedColumns(rcm.propertyMappings(), lines, mappedCols);
            }
            if (values.isEmpty() && plainColumns && !mappedCols.isEmpty()) {
                p.rows(b.distinct(b.select(p.rows(), List.copyOf(mappedCols))));
            } else if (!values.isEmpty() || !mappedCols.isEmpty() || !lineSlots.isEmpty()) {
                // over the main table's mapped columns (never its unmapped key, which would defeat the distinct), the
                // values, the columns the lines' joins start from, and those joins' slots, whose columns follow from
                // those: the materializer swaps each slot a query reads for its columns and drops the others
                List<String> cols = new ArrayList<>(mappedCols);
                if (!values.isEmpty()) {
                    p.rows(b.extend(p.rows(), "row", row -> {
                        RelOpTranslator over = p.over(row);
                        List<BodyBuilder.Column> columns = new ArrayList<>(values.size());
                        for (Computed value : values) {
                            String name = "distinct_" + columns.size() + "__" + value.line().propertyName();
                            columns.add(new BodyBuilder.Column(name, over.value(value.by())));
                            p.distinctValues.put(value.line(), name);
                            cols.add(name);
                        }
                        return columns;
                    }));
                }
                cols.addAll(lineSlots);
                p.rows(b.distinct(p.rows(), cols));
            } else {
                // no mapped column and no slot: nothing to dedup BY. Loud,
                // never distinct over the physical row.
                throw new UnsupportedMappingException("~distinct on '" + rcm.className()
                        + "' maps no main-table column and carries no join slot —"
                        + " nothing to dedup by; mapping=" + md.qualifiedName());
            }
        }

    }

    /**
     * One line's field into a set's or an embedded mapping's constructor: a later line of a property replaces the
     * field (a property routed to two sets, or embedded and joined, is one field), but where lite cannot write one of
     * them the property is refused.
     *
     * <p>But A DATA TYPE'S PROPERTY WITH TWO LINES ({@link MappingReferences#dataTypeMappedAgain}), which is BOUND A
     * SECOND TIME, as the mapping has it ({@code again}): the type-checker refuses a property a set's function
     * binds twice where a query reads it ({@code NewChecker}), and any other query answers. Legend-engine 4.145.0
     * refuses such a query too ("DataType properties must have exactly one mapping per set",
     * {@code core/pure/router/store/builder.pure}); lite answered it with the last line until 2026-12-18. A data
     * type's property is read through its binding and nothing else, so the refusal reaches every reader of it.
     *
     * <p>A CLASS'S property with two lines to one set is not refused here, and is answered as before this change
     * (the first line's join; in a set that extends another, the last's; where the lines name a set that is not
     * the root, a union's member among them, both lines' rows):
     * neither upstream's answer, found and measured (the record's section 12), and a change of its own. It is a
     * navigation, read through its join's slot and its routes besides its binding; three ways of refusing it in
     * this change each answered wrongly somewhere or went by legend-pure's count, which misses two lines with
     * another between.
     *
     * <p>{@code lines}: the constructor's lines, read again only where a field is named a second time;
     * {@code declared}, {@code at}: what their class declares of {@code pm}, line {@code at} of them. Returns
     * {@code again}, made on its first second binding: nearly every constructor has none.
     */
    static Map<String, BodyBuilder.Field> putField(Map<String, BodyBuilder.Field> fields,
            Map<String, BodyBuilder.Field> again, List<PropertyMapping> lines, PropertyMapping pm,
            BodyBuilder.Field field, @com.legend.base.Nullable Declared declared, int at) {
        BodyBuilder.Field before = fields.put(field.name(), field);
        if (before == null) {
            return again;
        }
        if (before.refused()) {
            fields.put(field.name(), before);      // its other lines alone are not the property's rows
        }
        if (!MappingReferences.dataTypeMappedAgain(lines, pm, declared, at)) {
            return again;
        }
        Map<String, BodyBuilder.Field> more = again.isEmpty() ? new LinkedHashMap<>() : again;
        more.put(field.name(), field);
        return more;
    }

    /** A line that computes its value, and what it computes it by. */
    private record Computed(PropertyMapping line, RelationalOperation by) {
    }

    /** Each of {@code pms} that is an expression, whose value a distinct set has a column of its own for
     *  ({@link Pipeline#distinctValues}). An enumeration's is its store's code: the set is distinct before it is
     *  decoded. */
    private static void computed(List<PropertyMapping> pms, List<ResolvedSet.Line> lines, List<Computed> into) {
        for (int i = 0; i < lines.size(); i++) {
            PropertyMapping pm = pms.get(i);
            ResolvedSet.Line line = lines.get(i);
            switch (pm) {
                case PropertyMapping.LocalProperty lp -> computed(List.of(lp.body()), line.subs(), into);
                case PropertyMapping.Embedded emb -> computed(emb.propertyMappings(), line.subs(), into);
                case PropertyMapping.OtherwiseEmbedded oe -> computed(oe.embedded(), line.subs(), into);
                case PropertyMapping.InlineEmbedded ignored -> {
                    ClassMapping.Relational read = Objects.requireNonNull(line.splice()).read();
                    if (read != null) {
                        computed(read.propertyMappings(), line.subs(), into);
                    }
                }
                case PropertyMapping.Expression e -> into.add(new Computed(pm, e.expression()));
                case PropertyMapping.EnumeratedExpression e -> into.add(new Computed(pm, e.expression()));
                case PropertyMapping.Column ignored -> { }
                case PropertyMapping.EnumeratedColumn ignored -> { }
                case PropertyMapping.JoinTerminalColumn ignored -> { }
                case PropertyMapping.Join ignored -> { }
            }
        }
    }

    /** {@code pm}'s value: {@code computed}, or the column a distinct computed it into. */
    static TypedSpec storeValue(PropertyMapping pm, TypedSpec row, Pipeline pipeline,
            java.util.function.Supplier<TypedSpec> computed) {
        String column = pipeline.distinctValues.get(pm);
        return column == null ? computed.get() : pipeline.b.read(row, column);
    }

    /** The MAIN-TABLE columns property mappings read into {@code sink}, each resolved as {@code lines} holds it;
     * TRUE when every one is a plain read (no join slot). An embedded
     * block contributes its sub-mappings' columns (they read the owner's
     * row); its otherwise-fallback join and every join-carrying mapping
     * answer FALSE — their reads ride a slot the dedup lists beside the
     * columns. */
    private static boolean collectMappedColumns(List<PropertyMapping> pms, List<ResolvedSet.Line> lines,
            Set<String> sink) {
        boolean plain = true;
        for (int i = 0; i < lines.size(); i++) {
            ResolvedSet.Line line = lines.get(i);
            List<ResolvedSet.Line> subs = line.subs();
            switch (pms.get(i)) {
                case PropertyMapping.Column c -> sink.add(c.column());
                case PropertyMapping.EnumeratedColumn ec -> sink.add(ec.column());
                case PropertyMapping.Expression ignored -> { }            // its value's column (computed)
                case PropertyMapping.EnumeratedExpression ignored -> { }
                case PropertyMapping.LocalProperty lp -> plain &= collectMappedColumns(List.of(lp.body()), subs, sink);
                case PropertyMapping.Embedded emb -> plain &= collectMappedColumns(emb.propertyMappings(), subs, sink);
                case PropertyMapping.OtherwiseEmbedded oe -> {
                    collectMappedColumns(oe.embedded(), subs, sink);
                    plain = false;
                }
                case PropertyMapping.Join ignored -> plain = false;
                case PropertyMapping.JoinTerminalColumn ignored -> plain = false;
                case PropertyMapping.InlineEmbedded ignored -> {
                    ClassMapping.Relational read = Objects.requireNonNull(line.splice()).read();
                    plain &= read == null || collectMappedColumns(read.propertyMappings(), subs, sink);
                }
            }
        }
        return plain;
    }

    /** Whether one of {@code lines}, or of the lines embedded in one, is read through a Binding. */
    static boolean throughBinding(List<PropertyMapping> lines) {
        return lines.stream().anyMatch(pm -> {
            PropertyMapping body = pm instanceof PropertyMapping.LocalProperty lp ? lp.body() : pm;
            return body.binding() != null
                    || body instanceof PropertyMapping.Embedded e && throughBinding(e.propertyMappings())
                    || body instanceof PropertyMapping.OtherwiseEmbedded oe && throughBinding(oe.embedded());
        });
    }

    /** Whether one of {@code lines}, a relation function set's, or of the lines embedded in one, is read through a
     *  Binding. */
    private static boolean columnsThroughBinding(List<ClassMapping.RelationFunction.Col> lines) {
        return lines.stream().anyMatch(c -> c.binding() != null || columnsThroughBinding(c.embedded()));
    }

    /** The set PINS a relational set's own property mappings declare
     * (property -> target set id): the {@code prop[setId]} Join PMs and
     * the stamped property target sets. A fact on the binding, read at
     * query time (engine R6). */
    static Map<String, List<String>> propertyPinsOf(ClassMapping.Relational rcm) {
        Map<String, List<String>> pins = new LinkedHashMap<>();
        for (PropertyMapping pm : rcm.propertyMappings()) {
            PropertyMapping body = pm instanceof PropertyMapping.LocalProperty lp ? lp.body() : pm;
            if (body instanceof PropertyMapping.Join j && j.targetSetId() != null) {
                List<String> l = pins.computeIfAbsent(j.propertyName(), k -> new ArrayList<>());
                if (!l.contains(j.targetSetId())) {
                    l.add(j.targetSetId());
                }
            }
            if (body instanceof PropertyMapping.OtherwiseEmbedded oe) {
                String pin = oe.fallback() instanceof PropertyMapping.Join fj
                        && fj.targetSetId() != null ? fj.targetSetId() : oe.fallbackSetId();
                List<String> l = pins.computeIfAbsent(oe.propertyName(), k -> new ArrayList<>());
                if (!l.contains(pin)) {
                    l.add(pin);
                }
            }
        }
        for (var e : rcm.propertyTargetSets().entrySet()) {
            List<String> l = pins.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
            if (!l.contains(e.getValue())) {
                l.add(e.getValue());
            }
        }
        return pins;
    }

    /** The ~primaryKey column NAMES (engine resolvePrimaryKey: declared
     * mapping identity first; the table's PK is only the fallback and is
     * resolved by the CONSUMER, which has store access). Only plain
     * ColumnRef entries carry a name — expression keys contribute none. */
    static List<String> declaredPrimaryKeyColumns(ClassMapping cm) {
        if (!(cm instanceof ClassMapping.Relational rcm)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (RelationalOperation op : rcm.primaryKey()) {
            if (op instanceof RelationalOperation.ColumnRef cr) {
                out.add(cr.column());
            }
        }
        return out;
    }



    // ====================================================================
    // Hop emission  —  Pass 1 (structural) and Pass 2 (nested JoinNav)
    // ====================================================================

    // ====================================================================
    // JoinNavigation collection (Pass 2 hoisting source)
    // ====================================================================

    // ====================================================================
    // PropertyMapping → constructor field (terminal projection)
    // ====================================================================

    /** Whether {@code pm}, a line of {@code owner} resolved as {@code line}, has a Binding lite does not read its
     *  property through ({@link BoundDocument}); {@code declared}: what {@code owner} declares of the lines. */
    static boolean notReadThroughItsBinding(PropertyMapping pm, ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared, boolean grouped) {
        return pm.binding() != null && (grouped || document(line, owner, declared) == null);
    }

    /** What is read of a line through its Binding, as {@code line} resolved it: null where none is, a line of no
     *  JSON Binding among them. {@code declared}: what the line's class {@code owner} declares of its lines. */
    static BoundDocument.@com.legend.base.Nullable Shape document(ResolvedSet.Line line, String owner,
            @com.legend.base.Nullable Declared declared) {
        Found<BoundDocument.Shape> found = line.document();
        if (found == null) {
            return null;
        }
        if (declared == null) {
            throw new IllegalStateException("class unresolved on a hierarchy walk (a real model gap): " + owner);
        }
        return found.get();
    }

    // ====================================================================
    // ~filter (Direct + JoinMediated)  —  doc §5.3.2, §5.3.3
    // ====================================================================

    /** The condition of the filter {@code fd} of the database {@code dbFqn} as a set filtered by it directly reads it,
     *  which is the one whose joins the set's walk hoists. A set over a VIEW: the condition's references to the view's
     *  root table resolve through the frame. A set over a TABLE whose filter names a view's columns reads the view's
     *  expressions (the base table in scope). */
    static RelationalOperation directCondition(DatabaseDefinition.FilterDefinition fd, String dbFqn, String mainDb,
            String mainTable, ResolvedMapping md, ModelBuilder model) {
        RelationalOperation written = JoinChainEmission.nullSafe(fd.condition(), dbFqn, model);
        return model.findView(mainDb, mainTable).isPresent()
                ? ViewRelation.frameRewriteIfView(written, mainDb, mainTable, md, model)
                : ViewRelation.inlineViewRefs(written, dbFqn, model, null);
    }

    /** A direct {@code ~filter} over {@code rows}, which {@code by} wrote: its {@code condition} is the one
     *  {@link #directCondition} gives. */
    static TypedSpec applyDirectFilter(TypedSpec rows, Pipeline by, RelationalOperation condition) {
        return by.b.filter(rows, "row", row -> by.over(row).translate(condition));
    }

    // ====================================================================
    // ~groupBy with aggregate fn1/fn2 decomposition  —  doc §5.3.5
    // ====================================================================

    // ====================================================================
    // AssociationMapping → predicate function  —  doc §5.6.1
    // ====================================================================

    // ====================================================================
    // EnumeratedColumn  —  doc §5.4.2
    // ====================================================================

    /** The enumeration mapping an enum-mapped read decodes through, or why there is none (or why it cannot
     *  decode): {@code refusal} non-null exactly when {@code mapping} is null. */
    record EnumDecode(@com.legend.base.Nullable EnumerationMapping mapping,
            @com.legend.base.Nullable String refusal) {
    }

    /**
     * ONE resolution of an enum-mapped property's enumeration mapping, read by the record (MappingReferences
     * refuses the model with the reason, before anything is expanded) and by the decode chain
     * ({@link #translateEnumeratedSource}, which then meets no reason the record let through): the mapping by its
     * id, or for an anonymous reference by the property's declared enumeration (one, never two); every value it
     * maps declared by the enumeration, each with a source value — in the order the decode chain reads them, the
     * last value first.
     */
    static EnumDecode enumDecode(String propertyName, @com.legend.base.Nullable String enumMappingId,
            ResolvedMapping md, String ownerClassFqn, ModelBuilder model) {
        return enumDecode(propertyName, enumMappingId, md, enumMappingId != null ? null
                : model.knowledge().propertyType(model.knowledge().mappedClass(md.qualifiedName(), ownerClassFqn),
                        propertyName), model);
    }

    /** {@link #enumDecode(String, String, ResolvedMapping, String, ModelBuilder)} of a property declared as
     *  {@code declaredType}, which an anonymous reference is resolved by. */
    static EnumDecode enumDecode(String propertyName, @com.legend.base.Nullable String enumMappingId,
            ResolvedMapping md, @com.legend.base.Nullable TypeExpression declaredType, ModelBuilder model) {
        EnumerationMapping em = null;
        List<EnumerationMapping> ems =
                md.enumerationMappingsWithIncludes();
        if (enumMappingId != null) {
            // engine getEnumerationMappingId (HelperMappingBuilder:348-351):
            // an anonymous enum mapping's IMPLICIT id is its enumeration FQN
            // with :: -> _ — references by that spelling resolve
            for (EnumerationMapping cand : ems) {
                String candId = com.legend.model.SetId.of(cand.mappingId(), cand.enumName());
                if (enumMappingId.equals(candId)) { em = cand; break; }
            }
        } else {
            // ANONYMOUS reference — resolved by the PROPERTY's declared enum
            // type. Names are FQNs here (NameResolver runs before the
            // normalizer). Two mappings for the SAME enum need the id
            // spelled — loud, never arbitrary.
            String enumFqn = declaredType instanceof TypeExpression.NameRef nr ? nr.name() : null;
            for (EnumerationMapping cand : ems) {
                if (cand.enumName().equals(enumFqn)) {
                    if (em != null) {
                        return new EnumDecode(null, "enum-mapped property '" + propertyName + "' uses an"
                              + " anonymous EnumerationMapping but '" + enumFqn
                              + "' has more than one — name the mapping id; mapping="
                              + md.qualifiedName());
                    }
                    em = cand;
                }
            }
        }
        if (em == null) {
            return new EnumDecode(null, enumMappingId != null
                            ? "enum-mapped property '" + propertyName + "' references unknown "
                                    + "enum mapping '" + enumMappingId + "'; mapping="
                                    + md.qualifiedName()
                            : "enum-mapped property '" + propertyName + "' uses an anonymous"
                                    + " EnumerationMapping but no mapping for the property's"
                                    + " enum type exists (or the property is not enum-typed);"
                                    + " mapping=" + md.qualifiedName());
        }
        List<EnumerationMapping.EnumValueMapping> values = em.valueMappings();
        // An entry naming a NON-EXISTENT enum value is a COMPILE error —
        // the real engine resolves every entry against the enumeration
        // (HelperMappingBuilder.processEnumMapping); silently skipping it
        // turned typos into NULL rows in [1] slots (audit).
        List<String> knownValues = model.findEnum(em.enumName())
                .map(EnumDefinition::values).orElseGet(MissProbe::miss);
        for (int i = values.size() - 1; i >= 0; i--) {
            EnumerationMapping.EnumValueMapping ev = values.get(i);
            if (knownValues != null && !knownValues.contains(ev.enumValue())) {
                return new EnumDecode(null, "EnumerationMapping '" + em.mappingId() + "' maps value '"
                                + ev.enumValue() + "' which enumeration '"
                                + em.enumName() + "' does not declare");
            }
            if (ev.sourceValues().isEmpty()) {
                return new EnumDecode(null, "EnumerationMapping '" + enumMappingId + "' value '"
                      + ev.enumValue() + "' declares no source values; cannot build "
                      + "a match condition for property '" + propertyName
                      + "'. Mapping=" + md.qualifiedName());
            }
        }
        return new EnumDecode(em, null);
    }

    /** The value {@code em} gives {@code read}: each mapped value tests its source values in turn. No match is
     *  {@code []}, or raises {@code unmapped}, where there is one to say. */
    static TypedSpec decode(BodyBuilder b, EnumerationMapping em, TypedSpec read,
            @com.legend.base.Nullable String unmapped) {
        TypedSpec decoded = b.none();
        List<EnumerationMapping.EnumValueMapping> values = em.valueMappings();
        for (int i = values.size() - 1; i >= 0; i--) {
            EnumerationMapping.EnumValueMapping ev = values.get(i);
            TypedSpec disj = null;
            for (EnumerationMapping.SourceValue sv : ev.sourceValues()) {
                TypedSpec eq = b.call("equal", read, sourceValue(b, sv));
                disj = disj == null ? eq : b.call("or", disj, eq);
            }
            TypedSpec matches = java.util.Objects.requireNonNull(disj,
                    "a value the record let through declares a source value");
            TypedSpec then = b.enumValue(em.enumName(), ev.enumValue());
            decoded = unmapped != null && i == values.size() - 1
                    ? b.choiceOrRaise(matches, then, unmapped, b.enumValue(em.enumName(), values.get(0).enumValue()))
                    : b.choice(matches, then, decoded);
        }
        return decoded;
    }

    private static TypedSpec sourceValue(BodyBuilder b, EnumerationMapping.SourceValue value) {
        if (value instanceof EnumerationMapping.SourceValue.StringValue s) {
            return b.text(s.value());
        }
        if (value instanceof EnumerationMapping.SourceValue.IntegerValue i) {
            return b.whole(i.value());
        }
        if (value instanceof EnumerationMapping.SourceValue.EnumRef er) {
            return b.enumValue(er.enumPath(), er.enumValueName());
        }
        // a gap of lite's, refused when a query needs it (the normalizer on demand, 2026-12-16)
        throw new UnsupportedMappingException("Unhandled SourceValue: " + value);
    }

    // ====================================================================
    // Low-level helpers
    // ====================================================================

    /**
     * Substitute view-column refs whose view's physical root IS the source
     * relation. {@code backingView}: the class's own, whose row semantics
     * already live in the class pipeline.
     */
    static RelationalOperation resolveViewRefsInJoin(RelationalOperation op,
            String db, @com.legend.base.Nullable String sourceTable,
            ModelBuilder model, LiftedViews views, @com.legend.base.Nullable ResolvedMapping md,
            @com.legend.base.Nullable String backingView) {
        return resolveViewRefsInJoin(op, db, sourceTable, model, views, md, backingView, null, false);
    }

    /** {@code anySide}: substitute plain-view refs on EITHER side of the
     * condition (remediation T1.10 — the association's REVERSE end joins
     * through a view over the TARGET's physical table); frame refs
     * (source frame, backing view, {@code keepTargetView} = a
     * view-mapped target class's own frame) stay VERBATIM — frame rows
     * carry the declared view columns. */
    static RelationalOperation resolveViewRefsInJoin(RelationalOperation op,
            String db, @com.legend.base.Nullable String sourceTable,
            ModelBuilder model, LiftedViews views, @com.legend.base.Nullable ResolvedMapping md,
            @com.legend.base.Nullable String backingView,
            @com.legend.base.Nullable String keepTargetView,
            boolean anySide) {
        return resolveViewRefsInJoin(op, db, sourceTable, model, views, md, backingView, keepTargetView, anySide,
                null);
    }

    /** {@code path}: the views' columns gone into to reach {@code op}. */
    private static RelationalOperation resolveViewRefsInJoin(RelationalOperation op,
            String db, @com.legend.base.Nullable String sourceTable,
            ModelBuilder model, LiftedViews views, @com.legend.base.Nullable ResolvedMapping md,
            @com.legend.base.Nullable String backingView,
            @com.legend.base.Nullable String keepTargetView,
            boolean anySide, com.legend.compiler.element.@com.legend.base.Nullable ViewColumnPath path) {
        if (!(op instanceof RelationalOperation.ColumnRef cr)) {
            return op.mapChildren(x -> resolveViewRefsInJoin(x, db, sourceTable, model, views, md, backingView,
                    keepTargetView, anySide, path));
        }
        String crDb = cr.databaseName() != null ? cr.databaseName() : db;
        var view = model.findView(crDb, cr.table()).orElseGet(MissProbe::miss);
        if (view == null) {
            return cr;
        }
        String phys = views.mainTable(view);
        if (anySide
                ? (cr.table().equals(backingView)
                        || cr.table().equals(sourceTable)
                        || cr.table().equals(keepTargetView))
                : !viewChainReaches(phys, sourceTable, crDb, model, views)) {
            return cr;
        }
        if (!cr.table().equals(backingView) && (view.filter() != null
                || view.distinct() || GroupBySynthesis.groups(view))) {
            // substituting the column expression alone would DROP the
            // view's row semantics (filter/distinct/groupBy) — the
            // join would match rows the view excludes. EXEMPT: the
            // class's OWN backing view (its pipeline already applies
            // those semantics; the condition only needs the columns).
            throw new UnsupportedMappingException(
                    "Join references view '" + cr.table() + "' with "
                  + (view.filter() != null ? "~filter" : view.distinct()
                          ? "~distinct" : "~groupBy")
                  + " semantics as its source side; joins over"
                  + " non-plain views are a roadmap feature. "
                  + ViewRelation.owner(md, db));
        }
        for (DatabaseDefinition.ViewDefinition.ViewColumnMapping vc
                : view.columnMappings()) {
            if (vc.name().equals(cr.column())) {
                // a view-on-view column substitutes to ANOTHER view's
                // column (ProductTableViewNested.id -> ProductTableView
                // .id) — re-resolve so the chain flattens to the
                // physical root.
                return resolveViewRefsInJoin(vc.expression(), db, sourceTable, model, views, md, backingView,
                        keepTargetView, anySide,
                        com.legend.compiler.element.ViewColumnPath.into(vc, view, crDb, path));
            }
        }
        return cr;
    }

    /** Whether {@code start} IS {@code sourceTable} or reaches it walking
     * DOWN a view-on-view chain (each layer's inferred main table). The
     * source-side test of {@link #resolveViewRefsInJoin} must see through
     * stacked views — one-layer equality missed ProductTableViewNested
     * (over ProductTableView over ProductTable) as the pipeline's own row. */
    private static boolean viewChainReaches(String start,
            @com.legend.base.Nullable String sourceTable, String db, ModelBuilder model, LiftedViews views) {
        String walk = start;
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (seen.add(walk)) {
            if (walk.equals(sourceTable)) {
                return true;
            }
            DatabaseDefinition.ViewDefinition v =
                    model.findView(db, walk).orElseGet(MissProbe::miss);
            if (v == null) {
                return false;
            }
            walk = views.mainTable(v);
        }
        return false;
    }

    /**
     * A join landing ON a view has no physical target relation yet — wall it
     * AT SYNTH TIME so the failure stays inside the per-class poison catch.
     * Without this, the synth body carries an unknown-table tableReference
     * whose type-check failure (phase F, OUTSIDE the catch) sinks the WHOLE
     * mapping for every class. Views as join targets = roadmap slice.
     */
    static void requireNonViewTarget(String targetTable, String db,
            String joinName, ModelBuilder model, ResolvedMapping md) {
        if (model.findView(db, targetTable).isPresent()) {
            throw new UnsupportedMappingException(
                    "Join '" + joinName + "' targets view '" + targetTable
                  + "'; views as JOIN TARGETS are a roadmap feature (the view"
                  + " must expand as a relation at the join hop). mapping="
                  + md.qualifiedName());
        }
    }

    static String determineTargetTable(RelationalOperation cond, @com.legend.base.Nullable String sourceTable,
                                              String joinName, @com.legend.base.Nullable String ownerLabel,
                                              int hopIndex, String mappingFqn) {
        if (containsTargetColumnRef(cond)) {
            return java.util.Objects.requireNonNull(sourceTable,
                    "target-column-ref join condition with unknown source table");
        }
        Set<String> tables = new LinkedHashSet<>();
        RelOpTranslator.collectTablesIn(cond, tables);
        boolean readsSource = tables.remove(sourceTable);
        if (tables.size() == 1) return tables.iterator().next();
        if (tables.isEmpty()) {
            // in a mapping, lite's own rewriting's: a declared join naming one table and no {target}, or none, is
            // refused when the database is checked (ModelIntegrity, phase F), so only the view resolution leaves a
            // condition reading its source table alone (a join between a view and the table the view reads:
            // JoinChainEmission.plainClassViewCond) -- a gap, refused when a query needs it (the second audit of
            // PR #323, M1(a), 2026-12-17), in a view's lift as in a mapping's expansion
            throw RelOpTranslator.gap("Join '" + joinName + "' reads no table other than its source '"
                  + sourceTable + "' once its views are resolved, and has no {target} marker; owner=" + ownerLabel
                  + ", hop " + hopIndex + ", mapping=" + mappingFqn);
        }
        if (sourceTable != null && !readsSource) {
            // a hop whose join does not read the table its chain has reached: legend-pure refuses the mapping, and
            // legend-engine refuses it but in an association mapping's line, which it compiles with a warning; the
            // editions that compile it refuse a query that reaches it here
            // (a caller names its mapping as written, or as the owner a view names, "mapping=..." or "store=...")
            throw new UnsupportedMappingException("Mapping error: the join '" + joinName + "' does not join the table '"
                    + sourceTable + "', which its chain has reached; PM='" + ownerLabel + "', hop " + hopIndex + ", "
                    + (mappingFqn.contains("=") ? mappingFqn : "mapping=" + mappingFqn));
        }
        throw new UnsupportedMappingException(
                "Join '" + joinName + "' references multiple non-source tables "
              + tables + "; multi-table joins not supported. owner=" + ownerLabel
              + ", hop " + hopIndex + ", mapping=" + mappingFqn);
    }

    /** Whether {@code op} writes {@code {target}}; a join navigation here is a gap of lite's. */
    static boolean containsTargetColumnRef(RelationalOperation op) {
        return switch (op) {
            case RelationalOperation.TargetColumnRef ignored -> true;
            case RelationalOperation.ColumnRef ignored       -> false;
            case RelationalOperation.Literal ignored         -> false;
            case RelationalOperation.FunctionCall fc         ->
                    fc.args().stream().anyMatch(x -> containsTargetColumnRef(x));
            case RelationalOperation.Comparison c            ->
                    containsTargetColumnRef(c.left()) || containsTargetColumnRef(c.right());
            case RelationalOperation.BooleanOp b             ->
                    containsTargetColumnRef(b.left()) || containsTargetColumnRef(b.right());
            case RelationalOperation.IsNull n                -> containsTargetColumnRef(n.operand());
            case RelationalOperation.IsNotNull n             -> containsTargetColumnRef(n.operand());
            case RelationalOperation.Group g                 -> containsTargetColumnRef(g.inner());
            case RelationalOperation.ArrayLiteral a          ->
                    a.elements().stream().anyMatch(x -> containsTargetColumnRef(x));
            case RelationalOperation.Lambda lam              -> containsTargetColumnRef(lam.body());
            case RelationalOperation.LambdaParam ignored     -> false;
            case RelationalOperation.JoinNavigation ignored ->
                    throw RelOpTranslator.gap("JoinNavigation inside join condition");
        };
    }

    /**
     * Translate a {@link RelationalOperation} into a Pure value
     * expression. Nested {@link RelationalOperation.JoinNavigation}
     * nodes resolve via the hoisted prelude: each chain has been
     * emitted as a clean {@code join(~alias, ...)} step in Pass 2, so
     * its sub-row is reachable as {@code $row.<alias>}, and the
     * terminal column (if any) reads from that sub-row.
     */

    static String simpleTypeName(String name) {
        int idx = name.lastIndexOf("::");
        return idx < 0 ? name : name.substring(idx + 2);
    }

    /** Whether {@code stored} is a Boolean. */
    static boolean truth(ClassDefinition.@com.legend.base.Nullable PropertyDefinition stored) {
        return stored != null && stored.type() instanceof TypeExpression.NameRef of
                && "Boolean".equals(BodyBuilder.primitive(of.name()));
    }

    /** Whether {@code written}, which a person wrote for a Boolean property, holds the string 'true' or 'false' for a
     *  truth: it is one, or an {@code if} of two one-expression branches of no parameter of which either does. */
    private static boolean holdsTruths(ValueSpecification written) {
        if (written instanceof CString cs) {
            return cs.value().equals("true") || cs.value().equals("false");
        }
        List<ValueSpecification> branches = branches(written);
        return !branches.isEmpty() && (holdsTruths(branches.get(0)) || holdsTruths(branches.get(1)));
    }

    /** {@code written}, over {@code row}, each such string the truth it spells ({@link RelOpTranslator#truths}, of an
     *  operation). */
    private static TypedSpec truths(BodyBuilder b, ValueSpecification written, TypedSpec row) {
        if (!holdsTruths(written)) {
            return b.written(written, row);
        }
        if (written instanceof CString cs) {
            return b.truth(cs.value().equals("true"));
        }
        List<ValueSpecification> branches = branches(written);
        return b.choice(b.written(((AppliedFunction) written).parameters().get(0), row),
                truths(b, branches.get(0), row), truths(b, branches.get(1), row));
    }

    /** What each branch of {@code written} answers, an {@code if} of two branches of one expression and no parameter;
     *  none of any other expression. */
    private static List<ValueSpecification> branches(ValueSpecification written) {
        if (!(written instanceof AppliedFunction af)
                || !com.legend.compiler.ResolvedNames.names(af,
                        Pure.IF__BOOLEAN_1__FUNCTION_1__FUNCTION_1.qualifiedName())
                || af.parameters().size() != 3
                || !(af.parameters().get(1) instanceof LambdaFunction first) || !first.parameters().isEmpty()
                || first.body().size() != 1
                || !(af.parameters().get(2) instanceof LambdaFunction second) || !second.parameters().isEmpty()
                || second.body().size() != 1) {
            return List.of();
        }
        return List.of(first.body().get(0), second.body().get(0));
    }
}
