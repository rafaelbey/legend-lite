package com.legend.compiler;

import com.legend.model.ImportScope;
import com.legend.model.ParsedModel;
import com.legend.protocol.TypeExpression;
import com.legend.model.AssociationDefinition;
import com.legend.model.ClassDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassMapping;
import com.legend.model.MappingInclude;
import com.legend.model.PropertyMapping;
import com.legend.model.ConnectionDefinition;
import com.legend.model.DatabaseDefinition;
import com.legend.model.DatabaseDefinition.FilterDefinition;
import com.legend.model.DatabaseDefinition.JoinDefinition;
import com.legend.model.DatabaseDefinition.ViewDefinition;
import com.legend.model.EnumDefinition;
import com.legend.model.Function;
import com.legend.model.FunctionDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.NativeFunctionDefinition;
import com.legend.model.PackageableElement;
import com.legend.model.ProfileDefinition;
import com.legend.model.RuntimeDefinition;
import com.legend.model.ServiceDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Indexed view of a {@link ParsedModel}.
 *
 * <p>Mirrors engine's {@code com.gs.legend.model.PureModelBuilder} as
 * the symbol-table layer between parser and downstream phases (the
 * normalizer today; type checker, spec compiler, executor tomorrow).
 * Each phase consumes {@code ModelBuilder} instead of walking
 * {@link ParsedModel} and rebuilding lookups locally.
 *
 * <h2>Lifecycle</h2>
 * ONE index per graph (T4.1 step 2). Built with {@link #from(ParsedModel)}
 * from the name-resolved, knowledge-adopted elements BEFORE Phase E;
 * Phase E reads it and writes nothing into it (its products ride the
 * compiled mapping); at the E&rarr;F gate {@link #add(List)} indexes
 * those products and the boot layer's prepared elements. After the gate
 * a lookup may still write: {@link #findMapping}, a lifted function's
 * lookup and the listings of functions and mappings ({@link #functions},
 * {@link #mappings}) run a legacy mapping's waiting expansion and index its
 * products (the normalizer on demand, 2026-12-16), the two lazy indexes
 * rebuild on first read after a batch, and a model's function tables' first
 * question starts the record of the functions the index meets from then on
 * ({@link #functionsMet}, 2026-12-20), which each later expansion writes
 * to. So an instance is shared across
 * threads only once nothing waits ({@link #expandAll}; the boot and library
 * layers are built expanded, {@code Compiler.Layer.expanded}) and its tables
 * have taken their moment, or under a lock (a held model's,
 * {@code HeldModels.with}): the fourth audit of PR #323, S1, the audits of
 * PR #330, and the second audit of PR #398.
 *
 * <h2>Storage layout</h2>
 * Matches engine: every {@link PackageableElement} kind gets its own
 * {@link ArrayList} indexed by id from a single {@link SymbolTable}.
 * Lookups by FQN go through the symbol table to obtain an id, then a
 * direct {@code ArrayList.get(id)}. {@link Function}s (overload sets)
 * use {@code ArrayList<List<Function>>}; all other kinds are at most
 * one entry per FQN.
 *
 * <h2>What this layer does NOT do</h2>
 * <ul>
 *   <li><strong>No name resolution.</strong> {@code ModelBuilder}
 *       reads what is in {@link ParsedModel} verbatim. Imports &rarr;
 *       FQN expansion is the job of {@code ImportResolver} (runs
 *       before {@code ModelBuilder.from}).</li>
 *   <li><strong>No type checking.</strong> Bodies and references are
 *       not validated; that is the type checker's job.</li>
 *   <li><strong>No semantic computation</strong> beyond a tiny set of
 *       indexes the normalizer requires today (filters/joins/views per
 *       database). Mapping facts (which classes are mapped, poisons,
 *       unions) are Phase E's own products, never held here.</li>
 *   <li><strong>No mutation by a phase.</strong> Only the driver adds
 *       batches ({@link #add}); a phase that needs to record something
 *       records it on its own artifact.</li>
 * </ul>
 *
 * <h2>Validation performed at build time</h2>
 * <ul>
 *   <li>Within a single {@link MappingDefinition}, a class FQN may
 *       appear in at most one {@link ClassMapping}. Multiple
 *       {@code ClassMapping}s for the same class across different
 *       {@code MappingDefinition}s is allowed (each is its own setId
 *       namespace).</li>
 * </ul>
 * Cross-element validation (duplicate top-level FQNs, dangling
 * references, etc.) is the parser's or a later validator's job. This
 * class deliberately accepts last-write-wins for top-level kinds to
 * preserve current normalizer behavior.
 */
public final class ModelBuilder implements com.legend.compiler.StoreLookups {

    // ====================================================================
    // Storage
    // ====================================================================

    private final SymbolTable symbols = new SymbolTable();

    /** Element ids in REGISTRATION order across every {@link #add} batch
     * &mdash; the iteration order the accessors publish ("ingest order"),
     * independent of when a name was first interned as a reference. */
    private final ElementOrder elementOrder = new ElementOrder();
    /** Ids taken in the shared packageable-element namespace across batches
     * &mdash; a second registration is a duplicate (D6b). */
    private final java.util.Set<Integer> registeredElements = new java.util.HashSet<>();

    // One slot per id; null where the kind doesn't apply to that id.
    private final ArrayList<ClassDefinition>       classes       = new ArrayList<>();
    private final ArrayList<AssociationDefinition> associations  = new ArrayList<>();
    /**
     * Association ends indexed by {@code ownerFqn -> propName ->} every
     * (association, end) injecting that property onto that class, in
     * declaration order — the ONE index behind {@link #findAssociationEnd}
     * and {@link #findAssociationOf}. Association navigation is on the
     * type checker's and the resolver's HOT PATH, so both are lookups, not
     * scans. Built on first use after a batch (all associations are
     * interned by then) and dropped when a batch is added.
     */
    private @com.legend.base.Nullable Map<String, Map<String, List<InjectedEnd>>>
            associationEndsByOwner;

    /** One association end injected onto a class. */
    private record InjectedEnd(AssociationDefinition association,
            AssociationDefinition.AssociationEndDefinition end) {
    }
    private final ArrayList<EnumDefinition>        enums         = new ArrayList<>();
    private final ArrayList<ProfileDefinition>     profiles      = new ArrayList<>();
    private final ArrayList<com.legend.model.MeasureDefinition> measures = new ArrayList<>();
    private final ArrayList<DatabaseDefinition>    databases     = new ArrayList<>();
    // Legacy mapping surface trees — MappingNormalizer reads
    // these. Canonical binding tables — Phase F / dispatch read these. Both can
    // be populated in one build: a model may mix legacy-DSL mappings and
    // clean-sheet (Door 1) mappings, which parse to the two record types.
    private final ArrayList<LegacyMappingDefinition> legacyMappings = new ArrayList<>();
    /**
     * Every legacy mapping's sets by EFFECTIVE id ({@link com.legend.model.SetId}), in ingest order and each mapping's
     * own order -- the index behind {@link #legacySetsWithId}. A pin no include shows is resolved model-wide by its id
     * (the normalizer's UnionSynthesis): scanned, every set of every mapping for every pin, it was 627,520 ids
     * computed in one compile of the trading desk's model, the most of its compile (2026-10-26). Built on first use and
     * dropped when a legacy mapping is added.
     */
    private @com.legend.base.Nullable Map<String, List<LegacySet>> legacySetsById;

    /** A legacy mapping's set, and the mapping defining it. */
    public record LegacySet(LegacyMappingDefinition defining, ClassMapping set) {
    }
    private final ArrayList<MappingDefinition>     mappings      = new ArrayList<>();
    /**
     * THE MAPPINGS WAITING FOR THEIR EXPANSION (the normalizer on demand,
     * docs/designs/2026-12-16-normalizer-on-demand.md): phase E checked each one's record and left its
     * compiled binding table and realizing functions to the first lookup that needs them -- {@link #findMapping}, a
     * function name the mapping lifts ({@code <mapping>$...}), or a listing of every mapping or function -- in
     * element order. An expansion runs once: it leaves this map when it runs, whatever it answers.
     */
    private final java.util.LinkedHashMap<String, com.legend.model.MappingExpansion> waiting =
            new java.util.LinkedHashMap<>();
    /** A mapping whose expansion failed: the failure, raised again at every use (a gap of lite's, refused when a
     *  query needs the mapping; or, from a strict build's ledger, the model's error). */
    private final Map<String, RuntimeException> failedExpansions = new HashMap<>();
    /** Every legacy mapping's expansion, run or waiting, in element order: what the compile route reads the
     *  functions it types from ({@code MappingExpansion#functionsOfPure}). */
    private final java.util.LinkedHashMap<String, com.legend.model.MappingExpansion> records =
            new java.util.LinkedHashMap<>();
    /** The mappings expanded in this index, in the order they were (the guard's count: a route that reads no
     *  mapping expands none). */
    private final java.util.LinkedHashSet<String> expandedMappings = new java.util.LinkedHashSet<>();
    private final ArrayList<ServiceDefinition>     services      = new ArrayList<>();
    /** {@code ###Data} elements — the bodies test suites reference by name. */
    private final ArrayList<com.legend.model.DataDefinition> dataElements = new ArrayList<>();
    private final ArrayList<com.legend.model.DataSpaceDefinition> dataSpaces = new ArrayList<>();
    /** {@code ###Lakehouse} ingests (LITE-DESIGN-lakehouse); each one's database is indexed with the databases. */
    private final ArrayList<com.legend.model.IngestDefinition> ingests = new ArrayList<>();
    /** {@code ###Lakehouse} deployments (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8). */
    private final ArrayList<com.legend.model.DeploymentDefinition> deployments = new ArrayList<>();
    /** {@code ###DataProduct} data products (docs/DEPLOYMENT_DESIGN_2026_11_14.md §7). */
    private final ArrayList<com.legend.model.DataProductDefinition> dataProducts = new ArrayList<>();
    /** {@code ###DataQualityValidation} rules (docs/designs/2026-12-24-data-quality-rules.md). */
    private final ArrayList<com.legend.model.DataQualityDefinition> dataQualityRules = new ArrayList<>();
    /** An ingest whose database could not be made, and why: thrown by the integrity pass (poison-not-drop). */
    private final java.util.LinkedHashMap<String, String> ingestErrors = new java.util.LinkedHashMap<>();
    private final ArrayList<RuntimeDefinition>     runtimes      = new ArrayList<>();
    private final ArrayList<ConnectionDefinition>  connections   = new ArrayList<>();
    /** Named model-store connections (Json/Xml/ModelChain) — indexed so a
     *  runtime binding to one is distinguishable from an undefined name;
     *  execution semantics (cross-baking a POINTED-AT model connection)
     *  arrive with the Runtime migration. */
    private final Map<String, com.legend.model.ModelConnectionDefinition>
            modelConnections = new java.util.LinkedHashMap<>();
    private final Map<String, com.legend.model.ModelChainConnectionDefinition>
            modelChainConnections = new java.util.LinkedHashMap<>();
    /** Each binding's model unit: its includes and its excludes, each paths joined by "," ({@link #bindingClasses}). */
    private final Map<String, String[]> bindingUnits = new java.util.HashMap<>();
    /** The bindings whose content is JSON. */
    private final java.util.Set<String> jsonBindings = new java.util.HashSet<>();
    /** The persistences and persistence contexts ({@code ###Persistence}), in registration order: checked by the
     *  model's integrity pass. */
    private final Map<String, com.legend.model.PersistenceDefinition> persistences = new java.util.LinkedHashMap<>();
    private final Map<String, com.legend.model.PersistenceContextDefinition> persistenceContexts =
            new java.util.LinkedHashMap<>();
    /** The execution environments ({@code ###Service}), in registration order: checked by the model's integrity
     *  pass. */
    private final Map<String, com.legend.model.ExecutionEnvironmentDefinition>
            executionEnvironments = new java.util.LinkedHashMap<>();
    /** The elements a section carries by kind and name ({@link com.legend.model.GenericSectionElementDefinition}):
     *  each one's kind, by path (a runtime component's binding is one of kind Binding). */
    private final Map<String, String> sectionElementKinds = new java.util.HashMap<>();
    /** The relational mappers ({@code ###QueryPostProcessor}), in registration order: checked by the model's
     *  integrity pass, applied by nothing yet. */
    private final Map<String, com.legend.model.RelationalMapperDefinition>
            relationalMappers = new java.util.LinkedHashMap<>();
    /** Foreign-flavor connections (ServiceStore/Deephaven/Mongo) — defined,
     *  carrying no database type; dialect selection skips them. */
    private final java.util.Set<String> foreignConnections =
            new java.util.HashSet<>();

    /**
     * Functions are overload sets keyed by FQN. Each slot holds the
     * ordered list of {@link Function} variants ({@link FunctionDefinition}
     * and/or {@link NativeFunctionDefinition}) for that FQN.
     */
    private final ArrayList<List<Function>>        functions     = new ArrayList<>();
    /** Engine signature id -> the overloads declaring it, registered with the
     *  function (a function's element name upstream IS its id). */
    private final java.util.Map<String, List<Function>> functionsById = new java.util.HashMap<>();

    /**
     * Per-database secondary lookup: {@code dbFqn} (interned id) &rarr;
     * {@code filterName} &rarr; {@link FilterDefinition}. Precomputed
     * during ingest to keep {@code ~filter [db]Name} resolution O(1).
     */
    private final Map<Integer, Map<String, FilterDefinition>> filtersByDb = new HashMap<>();

    /**
     * Per-database secondary lookup: {@code dbFqn} (interned id) &rarr;
     * {@code joinName} &rarr; {@link JoinDefinition}. Precomputed during
     * ingest to keep {@code @JoinName} resolution O(1).
     */
    private final Map<Integer, Map<String, IndexedJoin>> joinsByDb = new HashMap<>();

    /**
     * Per-database secondary lookup: {@code dbFqn} (interned id) &rarr;
     * {@code viewName} &rarr; {@link ViewDefinition}. Precomputed during
     * ingest to keep {@code ~mainTable [DB] V} view detection O(1). Keys
     * include both bare view names and {@code SCHEMA.VIEW} dotted forms
     * for per-schema views.
     */
    private final Map<Integer, Map<String, IndexedView>> viewsByDb = new HashMap<>();
    /** Every key of every map in {@link #viewsByDb}: a name no database declares a view by is no database's view,
     *  answered without the include walk ({@link #indexedView}). Most names asked are tables': the walk through every
     *  included database for each was a measured share of reading a large model in the browser's module
     *  (2026-12-16, docs/records/pmcd-json-speed-2026-12-15/). Only ever added to, as the maps only are. */
    private final java.util.Set<String> viewSpellings = new java.util.HashSet<>();
    /** Per-database tables by spelling ({@link TableIndex}), built at ingest
     * beside the join and view indexes. */
    private final Map<Integer, TableIndex> tablesByDb = new HashMap<>();
    private final Map<Integer, List<IndexedView>> viewsInOrder = new HashMap<>();

    /**
     * Element FQNs registered MORE THAN ONCE in the packageable-element
     * namespace. Recorded here at ingest — last-wins slotting
     * has already discarded the loser by the time integrity runs — and
     * THROWN by {@code ModelIntegrity} so the poison-not-drop/wallSink
     * discipline applies uniformly (D6b frontend-leniency batch).
     * Insertion-ordered for deterministic first-error reporting.
     */
    private final java.util.LinkedHashSet<String> duplicateElements =
            new java.util.LinkedHashSet<>();

    /** The elements whose names took their slots (by identity: an element added again claims none). */
    private final java.util.Set<PackageableElement> claimed =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private final ImportScope imports;
    private final java.util.Map<String, ImportScope> elementImports;

    // ====================================================================
    // Construction
    // ====================================================================

    private ModelBuilder(ImportScope imports) {
        this(imports, java.util.Map.of());
    }

    private ModelBuilder(ImportScope imports,
            java.util.Map<String, ImportScope> elementImports) {
        this.elementImports = elementImports;
        this.imports = imports;
    }

    /**
     * Builds an indexed view of {@code model}. Phased ingest, mirroring
     * engine's {@code PureModelBuilder.addSources} phasing so that
     * forward references resolve naturally regardless of element order:
     *
     * <ol>
     *   <li><b>Phase 1 — stubs.</b> Intern every element FQN. After this
     *       phase the {@link SymbolTable} has the full name universe;
     *       later phases can freely cross-reference by name.</li>
     *   <li><b>Phase 2 — data-model elements.</b> Classes, enums,
     *       profiles, associations, databases. These are the elements
     *       that mappings, services, runtimes may reference.</li>
     *   <li><b>Phase 3a — top-level definitions.</b> Mappings,
     *       services, functions (and natives), connections.</li>
     *   <li><b>Phase 3b — runtimes.</b> Their inline connections register here.</li>
     * </ol>
     *
     * Runs in O(N + filters + joins + views + json-connections).
     *
     * @param model parsed model (non-null); {@link ParsedModel#imports()}
     *              is carried through to {@link #imports()}.
     * @return immutable {@code ModelBuilder} ready for queries
     * @throws IllegalStateException if a {@link MappingDefinition}
     *         contains two {@link ClassMapping}s with the same class FQN
     */
    public static ModelBuilder from(ParsedModel model) {
        // the final audit of 9af16fbe58's J5 (2026-11-14): this entry asked nothing
        com.legend.base.RunScope.planning("index a model's elements (phases E and F)");
        Objects.requireNonNull(model, "model");
        ModelBuilder mb = new ModelBuilder(model.imports(),
                model.elementImports());
        mb.add(model.elements());
        return mb;
    }

    /** Every element's path, in registration order, the boot layer's among them where it joined this index. */
    public Stream<String> elementPaths() {
        return elementOrder.ids().mapToObj(symbols::nameOf);
    }

    /**
     * Index a BATCH of elements (T4.1 step 2: ONE index per graph — built
     * from the parsed elements before Phase E, then Phase E's products and
     * the boot layer's prepared elements are ADDED at the E&rarr;F gate;
     * nothing is re-indexed). An element already indexed under its FQN
     * (the same object) is skipped, so a normalized element list &mdash;
     * pass-through structural elements plus new compiled mappings and
     * lifted functions &mdash; adds exactly the new ones. Every batch runs
     * the same phases; the lazy indexes rebuild on the next read.
     */
    public void add(List<PackageableElement> elements) {
        List<PackageableElement> fresh = new ArrayList<>(elements.size());
        for (PackageableElement el : elements) {
            if (el instanceof com.legend.model.CleanSheetMappingDefinition cs) {
                // a clean-sheet mapping's name takes its slot at parse, as a DSL mapping's does (the surface itself
                // stays out of the index, and its normalized product registers by plain intern): one defined twice,
                // beside a DSL mapping of its name or under another element's is "Duplicated element" (PARK-25)
                claim(cs);
            }
            if (!indexed(el)) {
                fresh.add(el);
            }
        }
        if (fresh.isEmpty()) {
            return;
        }
        directSubclasses = null;
        associationEndsByOwner = null;
        knowledge = null;

        // Phase 1: intern every FQN so cross-references (e.g. a
        // RuntimeDefinition naming a Class) can resolve in any order;
        // registration order is the accessors' iteration order.
        for (PackageableElement el : fresh) {
            elementOrder.add(intern(el.qualifiedName()));
            // every element's name takes its slot, whatever its kind, as legend-engine refuses every duplicated
            // element; a function's path is its signature, and a mapping's expansion is named by its surface
            if (!(el instanceof Function) && !(el instanceof MappingDefinition)) {
                claim(el);
            }
        }

        // Phase 2: data-model elements. Order within this phase is
        // arbitrary; each element only depends on the symbol table.
        for (PackageableElement el : fresh) {
            switch (el) {
                case ClassDefinition cd -> putAtId(classes,
                        intern(cd.qualifiedName()), cd);
                case com.legend.model.PrimitiveExtensionDefinition pe -> {
                    primitiveExtensions.put(pe.qualifiedName(), pe.baseTypeName());
                    primitiveTypeVariables.put(pe.qualifiedName(), pe.typeVariables());
                }
                case AssociationDefinition ad -> putAtId(associations,
                        intern(ad.qualifiedName()), ad);
                case EnumDefinition ed -> putAtId(enums,
                        intern(ed.qualifiedName()), ed);
                case ProfileDefinition pd -> putAtId(profiles,
                        intern(pd.qualifiedName()), pd);
                case com.legend.model.MeasureDefinition me -> putAtId(measures,
                        intern(me.qualifiedName()), me);
                case DatabaseDefinition db -> ingestDatabase(db);
                default -> { /* phase 3 */ }
            }
        }

        // Phase 2b: each ingest's database, made from its datasets once the stores they read are indexed above (a
        // dataset made by a read of another store's table takes that table's columns). An ingest that cannot make
        // one is recorded and registers no database; the integrity pass throws its reason.
        // every ingest known by its name first: what one makes is asked of what it declares, whichever is made first
        for (PackageableElement el : fresh) {
            if (el instanceof com.legend.model.IngestDefinition ing) {
                putAtId(ingests, intern(ing.qualifiedName()), ing);
            }
        }
        for (PackageableElement el : fresh) {
            if (el instanceof com.legend.model.IngestDefinition ing) {
                try {
                    ingestDatabase(ing.database((db, schema, table) -> findTablePart(db, schema, table,
                            new java.util.HashSet<>()), read -> ingestMakes(read.database(), read.name())));
                } catch (IllegalArgumentException e) {
                    ingestErrors.put(ing.qualifiedName(), e.getMessage());
                }
            }
        }

        // Phase 3a: top-level definitions that may reference phase-2
        // elements. Lifted behavior functions (Phase E output) need no
        // special pass: they are ordinary FunctionDefinition elements,
        // ingested by the function arm exactly like user-written functions
        // (docs/CLEAN_SHEET_INVERSION.md §2.2); their reserved '$' sigil
        // cannot collide with a user-writable name in findFunction.
        for (PackageableElement el : fresh) {
            switch (el) {
                case LegacyMappingDefinition md -> {
                    requireNoDataSpaceInclude(md.qualifiedName(), md.includes());
                    ingestLegacyMapping(md);
                }
                case MappingDefinition md -> {
                    requireNoDataSpaceInclude(md.qualifiedName(), md.includes());
                    putAtId(mappings, intern(md.qualifiedName()), md);
                }
                case ServiceDefinition sd -> putAtId(services, intern(sd.qualifiedName()), sd);
                case com.legend.model.DataDefinition dd ->
                        putAtId(dataElements, intern(dd.qualifiedName()), dd);
                case com.legend.model.DataSpaceDefinition ds ->
                        putAtId(dataSpaces, intern(ds.qualifiedName()), ds);
                case com.legend.model.DeploymentDefinition dp ->
                        putAtId(deployments, intern(dp.qualifiedName()), dp);
                case com.legend.model.DataProductDefinition dp ->
                        putAtId(dataProducts, intern(dp.qualifiedName()), dp);
                case com.legend.model.DataQualityDefinition dq ->
                        putAtId(dataQualityRules, intern(dq.qualifiedName()), dq);
                case ConnectionDefinition cd -> putAtId(connections, intern(cd.qualifiedName()), cd);
                case com.legend.model.ModelConnectionDefinition mc ->
                        modelConnections.put(mc.qualifiedName(), mc);
                case com.legend.model.ModelChainConnectionDefinition mcc ->
                        modelChainConnections.put(mcc.qualifiedName(), mcc);
                case com.legend.model.RelationalMapperDefinition rm -> relationalMappers.put(rm.qualifiedName(), rm);
                case com.legend.model.ExecutionEnvironmentDefinition ee ->
                        executionEnvironments.put(ee.qualifiedName(), ee);
                case com.legend.model.PersistenceDefinition pe -> persistences.put(pe.qualifiedName(), pe);
                case com.legend.model.PersistenceContextDefinition pc ->
                        persistenceContexts.put(pc.qualifiedName(), pc);
                case com.legend.model.GenericSectionElementDefinition ge -> {
                    sectionElementKinds.put(ge.qualifiedName(), ge.kind());
                    if ("Binding".equals(ge.kind())
                            && ge.fields().containsKey(com.legend.model.ModelFromProtocol.BINDING_INCLUDES)) {
                        bindingUnits.put(ge.qualifiedName(), new String[] {
                                ge.fields().get(com.legend.model.ModelFromProtocol.BINDING_INCLUDES),
                                ge.fields().getOrDefault(com.legend.model.ModelFromProtocol.BINDING_EXCLUDES, "")});
                    }
                    if ("Binding".equals(ge.kind()) && "application/json".equals(
                            ge.fields().get(com.legend.model.ModelFromProtocol.BINDING_CONTENT_TYPE))) {
                        jsonBindings.add(ge.qualifiedName());
                    }
                }
                case FunctionDefinition fd -> appendFunction(fd);
                case NativeFunctionDefinition nfd -> appendFunction(nfd);
                default -> { /* phase 2 or phase 3b */ }
            }
        }

        // Phase 3b: runtimes (their inline connections register here).
        for (PackageableElement el : fresh) {
            if (el instanceof RuntimeDefinition rd) ingestRuntime(rd);
        }
    }

    /**
     * Index a library's prepared elements below this model's ({@code Compiler.compileModel(model, library)}): as
     * {@link #add}, and each of the library's mappings takes its name's slot by kind and path. A layer joins
     * normalized -- its mappings expanded, which register by plain intern, and no parsed mapping among them -- so a
     * model element of a library mapping's name is "Duplicated element", as the one text refuses it. Here, not at the
     * gate, where the model's own normalized mappings re-enter under names taken.
     */
    public void addLibrary(List<PackageableElement> below) {
        add(below);
        for (PackageableElement el : below) {
            if (el instanceof MappingDefinition md) {
                internElement(md.qualifiedName());
            }
        }
    }

    /** Whether {@code el} (this very object) already sits in its slot. */
    private boolean indexed(PackageableElement el) {
        int id = symbols.resolveId(el.qualifiedName());
        if (id == SymbolTable.UNRESOLVED) {
            return false;
        }
        return switch (el) {
            case ClassDefinition cd -> idGet(classes, id) == cd;
            case AssociationDefinition ad -> idGet(associations, id) == ad;
            case EnumDefinition ed -> idGet(enums, id) == ed;
            case ProfileDefinition pd -> idGet(profiles, id) == pd;
            case com.legend.model.MeasureDefinition me -> idGet(measures, id) == me;
            case DatabaseDefinition db -> idGet(databases, id) == db;
            case LegacyMappingDefinition md -> idGet(legacyMappings, id) == md;
            case MappingDefinition md -> idGet(mappings, id) == md;
            case ServiceDefinition sd -> idGet(services, id) == sd;
            case com.legend.model.DataDefinition dd -> idGet(dataElements, id) == dd;
            case com.legend.model.DataSpaceDefinition ds -> idGet(dataSpaces, id) == ds;
            case com.legend.model.IngestDefinition ing -> idGet(ingests, id) == ing;
            case com.legend.model.DeploymentDefinition dp -> idGet(deployments, id) == dp;
            case com.legend.model.DataProductDefinition dp -> idGet(dataProducts, id) == dp;
            case com.legend.model.DataQualityDefinition dq -> idGet(dataQualityRules, id) == dq;
            case ConnectionDefinition cd -> idGet(connections, id) == cd;
            case RuntimeDefinition rd -> idGet(runtimes, id) == rd;
            case Function fn -> {
                List<Function> overloads = idGet(functions, id);
                yield overloads != null && overloads.stream().anyMatch(f -> f == fn);
            }
            case com.legend.model.PrimitiveExtensionDefinition pe ->
                    primitiveExtensions.containsKey(pe.qualifiedName());
            case com.legend.model.ModelConnectionDefinition mc ->
                    modelConnections.get(mc.qualifiedName()) == mc;
            case com.legend.model.ModelChainConnectionDefinition mcc ->
                    modelChainConnections.get(mcc.qualifiedName()) == mcc;
            case com.legend.model.RelationalMapperDefinition rm -> relationalMappers.get(rm.qualifiedName()) == rm;
            case com.legend.model.ExecutionEnvironmentDefinition ee ->
                    executionEnvironments.get(ee.qualifiedName()) == ee;
            case com.legend.model.PersistenceDefinition pe -> persistences.get(pe.qualifiedName()) == pe;
            case com.legend.model.PersistenceContextDefinition pc -> persistenceContexts.get(pc.qualifiedName()) == pc;
            // the pre-E clean-sheet surface is Phase E's input only; the
            // index holds nothing for it
            case com.legend.model.CleanSheetMappingDefinition cs -> true;
            default -> false;
        };
    }

    private void claim(PackageableElement el) {
        if (claimed.add(el)) {
            internElement(el.qualifiedName());
        }
    }

    /** Intern + record a duplicate when {@code fqn}'s slot is already
     * taken in this build's shared element namespace (engine parity:
     * "Duplicated element"). Registration still proceeds last-wins; the
     * throw is ModelIntegrity's (poison-not-drop). */
    private int internElement(String fqn) {
        int id = intern(fqn);
        if (!registeredElements.add(id)) {
            duplicateElements.add(fqn);
        }
        return id;
    }

    /** Element FQNs registered more than once (see field doc; the refusal's kind,
     * {@code CompileKind.DUPLICATE_ELEMENT}, is ModelIntegrity's: J10, 2026-11-17). */
    public java.util.Set<String> duplicateElements() {
        return java.util.Collections.unmodifiableSet(duplicateElements);
    }

    private void ingestDatabase(DatabaseDefinition db) {
        int id = intern(db.qualifiedName());
        putAtId(databases, id, db);
        tablesByDb.put(id, TableIndex.of(db));
        // Precompute filter, join, and view secondary indexes.
        if (!db.filters().isEmpty() || !db.multiGrainFilters().isEmpty()) {
            Map<String, FilterDefinition> byName = new HashMap<>();
            for (FilterDefinition f : db.filters()) {
                byName.put(f.name(), f);
            }
            for (FilterDefinition f : db.multiGrainFilters()) {
                byName.put(f.name(), f);
            }
            filtersByDb.put(id, byName);
        }
        if (!db.joins().isEmpty()) {
            Map<String, IndexedJoin> byName = new HashMap<>();
            for (JoinDefinition j : db.joins()) {
                byName.put(j.name(), IndexedJoin.of(j));
            }
            joinsByDb.put(id, byName);
        }
        // Views: index both top-level and per-schema (schema-qualified)
        // forms. The same view is reachable as "V" (top-level) or as
        // "SCHEMA.V" (qualified) depending on how the user references
        // it from ~mainTable.
        if (!db.views().isEmpty() || !db.schemas().isEmpty()) {
            // THE ONE place a view's spelling is decided: a top-level view is
            // its bare name, a schema view is SCHEMA.NAME (reachable bare too,
            // first declared wins) — the accessor, the lift and every lookup
            // read the spelling from here
            Map<String, IndexedView> byName = new HashMap<>();
            List<IndexedView> declared = new ArrayList<>();
            // the flat views() list mirrors EVERY schema's views: a schema view is
            // indexed from its schema below, and only the default schema's here
            // (build rebuild Phase 3b, item 1a: F-L1, a schema view lifted twice)
            for (ViewDefinition v : db.defaultSchemaViews()) {
                IndexedView iv = new IndexedView(v, new ViewLift(db.qualifiedName(), v.name()));
                byName.put(v.name(), iv);
                declared.add(iv);
            }
            for (DatabaseDefinition.SchemaDefinition s : db.schemas()) {
                for (ViewDefinition v : s.views()) {
                    IndexedView iv = new IndexedView(v,
                            new ViewLift(db.qualifiedName(), s.name() + "." + v.name()));
                    byName.put(iv.lift().spelling(), iv);
                    byName.putIfAbsent(v.name(), iv);
                    declared.add(iv);
                }
            }
            if (!byName.isEmpty()) {
                viewsByDb.put(id, byName);
                viewSpellings.addAll(byName.keySet());
                viewsInOrder.put(id, List.copyOf(declared));
            }
        }
    }

    /** Precise primitives: extension FQN → declared base type name (chains allowed). */
    final java.util.Map<String, String> primitiveExtensions = new java.util.LinkedHashMap<>();

    /** Precise primitives: extension FQN → its declared type variables ({@code Primitive P(x:Integer[1])}). */
    private final java.util.Map<String, List<com.legend.protocol.ParameterDefinition>> primitiveTypeVariables =
            new java.util.LinkedHashMap<>();

    /** The type variables a declared primitive extension declares; empty when {@code fqn} declares none or is not
     *  a declared primitive extension. */
    public List<com.legend.protocol.ParameterDefinition> primitiveTypeVariables(String fqn) {
        return primitiveTypeVariables.getOrDefault(fqn, List.of());
    }

    /**
     * The BASE {@link Type.Primitive} behind a primitive-extension FQN,
     * chasing extension-of-extension chains. EXACT-FQN lookup only —
     * references resolve to FQNs in NameResolver (extensions are in
     * knownFqns), so fuzzy matching here would be the banned suffix-match
     * pattern (two same-simple-named extensions, or an extension whose FQN
     * suffix collides with a class, would silently mis-resolve).
     */
    /** The declared primitive-extension FQNs — {@code elementFqns()}
     * publishes them so NameResolver's {@code knownFqns} sees them and
     * the EXACT-FQN precondition above actually holds (leg 7b R0: a
     * simple {@code @ExtendedInteger} under a wildcard import never
     * qualified, so findPrimitiveExtension never matched). */
    public java.util.Set<String> primitiveExtensionFqns() {
        return primitiveExtensions.keySet();
    }

    public java.util.Optional<com.legend.compiler.element.type.Type.Primitive> findPrimitiveExtension(String name) {
        String cur = name;
        for (int hops = 0; hops < 16; hops++) {
            String base = primitiveExtensions.get(cur);
            if (base == null) {
                return java.util.Optional.empty();
            }
            var prim = com.legend.compiler.element.type.Type.Primitive.findByFqn(base);
            if (prim.isEmpty()) {
                prim = com.legend.compiler.element.type.Type.Primitive.findByFqn("meta::pure::metamodel::type::" + base);
            }
            if (prim.isPresent()) {
                return prim;
            }
            cur = base;
        }
        return java.util.Optional.empty();
    }

    /** What the primitive {@code name}, the platform's or a declared one, is declared to extend; null for one that
     *  extends no other primitive, and for any other type. */
    @com.legend.base.Nullable String primitiveAbove(String name) {
        String declared = primitiveExtensions.get(name);
        return declared != null ? declared : com.legend.compiler.element.type.Type.Primitive.above(name);
    }

    /** An include of a data space never reaches the index: {@code DataSpaceIncludes} reads it as the mapping it names
     *  before the model is indexed, so one here is a path past that step. */
    private static void requireNoDataSpaceInclude(String mapping, List<com.legend.model.MappingInclude> includes) {
        for (com.legend.model.MappingInclude inc : includes) {
            if (inc.namesDataSpace()) {
                throw new IllegalStateException("the mapping " + mapping + " reached the index with its include of"
                        + " the data space " + inc.mappingPath() + " unresolved (DataSpaceIncludes)");
            }
        }
    }

    private void ingestLegacyMapping(LegacyMappingDefinition md) {
        putAtId(legacyMappings, intern(md.qualifiedName()), md);
        legacySetsById = null;
        // R2: within one MappingDefinition a class maps EITHER once, or
        // through multiple set-ID'd ClassMappings of which exactly ONE
        // carries the root marker (* picks the .all() set). Duplicate set IDs
        // and two roots are refused here; no root at all is refused when the
        // mapping's record is checked (MappingValidation.run, over the sets
        // as written).
        java.util.Map<String, java.util.List<ClassMapping>> byClass = new java.util.LinkedHashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            byClass.computeIfAbsent(cm.className(), k -> new java.util.ArrayList<>()).add(cm);
        }
        for (var e : byClass.entrySet()) {
            if (e.getValue().size() == 1) {
                continue;
            }
            long roots = e.getValue().stream().filter(ClassMapping::root).count();
            Set<String> setIds = new LinkedHashSet<>();
            // a UNION Operation set needs no id of its own (its members do).
            // Identity = EFFECTIVE id (explicit or the engine's implicit
            // classFqn-underscored default) — raw setId() spuriously
            // rejected one-explicit-one-implicit and missed effective
            // collisions (audit 11a-F3).
            boolean idsDistinct = e.getValue().stream()
                    .allMatch(cm -> cm instanceof ClassMapping.Union && cm.setId() == null
                            || setIds.add(com.legend.model.SetId.of(cm)));
            // two roots, or two sets of one id: the index below cannot hold the mapping, so it is refused here, in
            // every build, in upstream's sentence (setsRefusal). Several sets of distinct ids and NO root load
            // here, and are the mapping's own error when its record is checked (MappingValidation.run: a module
            // build walls that mapping alone)
            if (roots > 1 || !idsDistinct) {
                throw setsRefusal(md, "MappingDefinition '" + md.qualifiedName() + "' contains multiple "
                        + "ClassMappings for class '" + e.getKey() + "'. Each "
                        + "MappingDefinition may map a given class at most once, "
                        + "or through distinct set IDs with exactly one root "
                        + "marker (*) naming the .all() set.");
            }
        }
        // CROSS-CLASS effective-id collision (engine MappingValidator spans
        // all class mappings): silent bySetId overwrites downstream would
        // bind extends/union references to the wrong set (audit 11a-F3).
        java.util.Map<String, String> idOwner = new java.util.HashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.Union && cm.setId() == null) {
                continue;
            }
            String effective = com.legend.model.SetId.of(cm);
            String prev = idOwner.putIfAbsent(effective, cm.className());
            if (prev != null && !prev.equals(cm.className())) {
                throw setsRefusal(md, "MappingDefinition '" + md.qualifiedName() + "': set id '"
                        + effective + "' is used by class mappings of both '"
                        + prev + "' and '" + cm.className()
                        + "' — duplicated set ids are ambiguous");
            }
        }
    }

    /**
     * Why a mapping this index cannot hold is refused: legend-engine's own sentence for it. The index holds a
     * working list of a mapping's sets, which is not the list the mapping writes (the reader skips a merge
     * Operation, another store's class mapping, a relational set that names no database), so what the index
     * counts is never what the sentence says: upstream's two rules are asked of the sets AS WRITTEN, the root count
     * ({@link #classMappingRoots}) and then the ids ({@link #idWrittenTwice}).
     *
     * <p>That is upstream's order of those two rules alone. A mapping broken in another way too may be refused by
     * legend-engine for that first: it checks an enumeration mapping's source values before the ids, and this
     * index is filled before the record's check runs.
     *
     * <p>Two roots or an id twice among the sets the index holds are the same among the sets as written wherever a
     * kept set's star is its written set's, which the text parser guarantees. {@code own}, the index's sentence
     * from before 2026-12-19, is what is left where neither rule answers: a stored JSON whose AggregationAware set
     * and its main mapping carry different stars.
     */
    private static com.legend.error.ModelException setsRefusal(LegacyMappingDefinition md, String own) {
        com.legend.error.ModelException roots = classMappingRoots(md);
        if (roots != null) {
            return roots;
        }
        String id = idWrittenTwice(md);
        return id != null ? duplicateClassMappingIds(id, md.qualifiedName())
                : new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.NORMALIZE, own);
    }

    /**
     * LEGEND-ENGINE'S RULE of a class's roots, the one implementation of it: a class the mapping maps by several
     * sets has exactly one root among them ({@code MappingCompilerExtension}, when it first builds the mapping;
     * legend-pure's {@code MappingValidator}, in nearly the same words). The refusal for the first class written
     * that breaks it, or null (legend-engine walks the classes in no fixed order, so of two classes that break it
     * it may name the other). Over the sets AS WRITTEN ({@link LegacyMappingDefinition#writtenSets}), the
     * mapping's own and no included mapping's: a merge Operation's set is often the root, and the sets lite adds
     * are not sets of the mapping.
     */
    public static com.legend.error.@com.legend.base.Nullable ModelException classMappingRoots(
            LegacyMappingDefinition md) {
        java.util.Map<String, int[]> setsAndRoots = new java.util.LinkedHashMap<>();
        for (LegacyMappingDefinition.WrittenSet set : md.writtenSets()) {
            int[] count = setsAndRoots.computeIfAbsent(set.className(), k -> new int[2]);
            count[0]++;
            if (set.root()) {
                count[1]++;
            }
        }
        for (java.util.Map.Entry<String, int[]> e : setsAndRoots.entrySet()) {
            if (e.getValue()[0] > 1 && e.getValue()[1] != 1) {
                return new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.NORMALIZE,
                        com.legend.error.CompileKind.CLASS_MAPPING_ROOTS,
                        java.util.List.of(e.getKey(), String.valueOf(e.getValue()[0]),
                                String.valueOf(e.getValue()[1])),
                        md.qualifiedName());
            }
        }
        return null;
    }

    /** The first id two of the mapping's own sets are written with, or null (the part of legend-engine's
     *  {@code collectAndValidateClassMappingIds} that needs no included mapping; the whole of it is
     *  {@code MappingClosures.Closure.duplicateWrittenId}). */
    private static @com.legend.base.Nullable String idWrittenTwice(LegacyMappingDefinition md) {
        Set<String> ids = new HashSet<>();
        for (LegacyMappingDefinition.WrittenSet set : md.writtenSets()) {
            if (!ids.add(set.id())) {
                return set.id();
            }
        }
        return null;
    }

    /** Legend-engine's refusal of a class mapping id taken twice in a mapping's closure, naming the first such id
     *  ({@code MappingValidator.validateMappingElementIds}): the one place the sentence is made, for upstream's
     *  rule over the written sets and for the index's own over the sets it holds. */
    public static com.legend.error.ModelException duplicateClassMappingIds(String id, String mapping) {
        return new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                com.legend.error.CompileKind.DUPLICATE_CLASS_MAPPING_IDS, java.util.List.of(id, mapping), mapping);
    }

    /** A runtime and its anonymous inline connections. */
    private void ingestRuntime(RuntimeDefinition rd) {
        putAtId(runtimes, intern(rd.qualifiedName()), rd);
        // Anonymous embedded connections (names carry the reserved '$'
        // sigil) register like their standalone twins, so the runtime's
        // bindings to them resolve in findConnection / isModelConnection.
        for (PackageableElement inline : rd.inlineConnections()) {
            switch (inline) {
                case ConnectionDefinition cd ->
                        putAtId(connections, intern(cd.qualifiedName()), cd);
                case com.legend.model.ModelConnectionDefinition mc ->
                        modelConnections.put(mc.qualifiedName(), mc);
                case com.legend.model.ModelChainConnectionDefinition mcc ->
                        modelChainConnections.put(mcc.qualifiedName(), mcc);
                case com.legend.model.GenericSectionElementDefinition ge ->
                        foreignConnections.add(ge.qualifiedName());
                default -> throw new IllegalStateException(
                        "unexpected inline connection kind: "
                                + inline.getClass().getSimpleName());
            }
        }
    }

    /** The functions this index met after a table first asked it for a moment ({@link #functionsMet}), each with its
     *  place in that order; null until a table asks. A function not here was met before every moment. The tables
     *  answered when asked read the functions as of a moment, as a table built whole at that moment would (2026-12-20,
     *  docs/records/compiler-perf-2026-12-19); recording only the functions met after the first moment (the few a
     *  mapping's expansion writes) costs a request nothing until a table asks. */
    private java.util.@com.legend.base.Nullable IdentityHashMap<Function, Integer> metLate;

    /** A moment {@link #functionsMetBefore} and the lookups beside it answer as of: now. The first one asked starts
     *  the record of the functions met after it. */
    public int functionsMet() {
        java.util.IdentityHashMap<Function, Integer> late = metLate;
        if (late == null) {
            late = new java.util.IdentityHashMap<>();
            metLate = late;
        }
        return late.size();
    }

    /** {@link #functionsSoFar()} as of the moment {@code met} ({@link #functionsMet}): the functions met before it,
     *  expanding nothing. */
    public List<Function> functionsMetBefore(int met) {
        List<Function> out = new ArrayList<>();
        functionsSoFar().forEach(f -> {
            if (metBefore(f, met)) {
                out.add(f);
            }
        });
        return out;
    }

    /** The functions whose engine signature id is exactly {@code qualifiedId}, met before the moment {@code met}, in
     *  the order met; expanding nothing. */
    public List<Function> functionsWithId(String qualifiedId, int met) {
        return metBefore(functionsById.get(qualifiedId), met);
    }

    /** The overloads at {@code fqn} met before the moment {@code met}, in the order met; expanding nothing. */
    public List<Function> functionsAt(String fqn, int met) {
        int id = symbols.resolveId(fqn);
        return metBefore(id == SymbolTable.UNRESOLVED ? null : idGet(functions, id), met);
    }

    private boolean metBefore(Function f, int met) {
        java.util.IdentityHashMap<Function, Integer> late = metLate;
        Integer at = late == null ? null : late.get(f);
        return at == null || at < met;
    }

    private List<Function> metBefore(@com.legend.base.Nullable List<Function> hit, int met) {
        if (hit == null || hit.isEmpty()) {
            return List.of();
        }
        List<Function> out = new ArrayList<>(hit.size());
        for (Function f : hit) {
            if (metBefore(f, met)) {
                out.add(f);
            }
        }
        return out;
    }

    private void appendFunction(Function fn) {
        int id = intern(fn.qualifiedName());
        ensureCapacity(functions, id);
        List<Function> overloads = functions.get(id);
        if (overloads == null) {
            overloads = new ArrayList<>(2);
            functions.set(id, overloads);
        }
        java.util.IdentityHashMap<Function, Integer> late = metLate;
        if (late != null && !late.containsKey(fn) && !holds(overloads, fn)) {
            late.put(fn, late.size());   // met after a moment: first met now (a function met again keeps its place)
        }
        overloads.add(fn);
        functionsById.computeIfAbsent(com.legend.model.SignatureMangle.mangle(fn),
                k -> new ArrayList<>(1)).add(fn);
    }

    private static boolean holds(List<Function> overloads, Function fn) {
        for (Function f : overloads) {
            if (f == fn) {
                return true;
            }
        }
        return false;
    }

    private int intern(String fqn) {
        return symbols.intern(fqn);
    }

    private static <T> void putAtId(ArrayList<T> list, int id, T value) {
        ensureCapacity(list, id);
        list.set(id, value);
    }

    private static <T> void ensureCapacity(ArrayList<T> list, int id) {
        while (list.size() <= id) {
            list.add(null);
        }
    }

    private static <T> @com.legend.base.Nullable T idGet(ArrayList<T> list, int id) {
        if (id < 0 || id >= list.size()) return null;
        return list.get(id);
    }

    // ====================================================================
    // Lookups by FQN
    // ====================================================================

    /** Lazily built DIRECT subclass index over the model's classes (super
     * FQN &rarr; declaring classes, ingest order); the model is fully
     * ingested before any consumer asks. */
    private @com.legend.base.Nullable Map<String, List<String>> directSubclasses;

    /** THE knowledge kernel over this index (F1): class lookup
     * native-first, the memoized subtype relation, the ancestor and
     * subtree walks — one implementation for Phase E and Phase F alike.
     * Derived from the index and rebuilt when a batch is added. */
    private @com.legend.base.Nullable KnowledgeLayer knowledge;

    public KnowledgeLayer knowledge() {
        KnowledgeLayer k = knowledge;
        if (k == null) {
            k = new KnowledgeLayer(this);
            knowledge = k;
        }
        return k;
    }

    /** The model classes that DIRECTLY extend {@code fqn} (ingest order;
     * empty when none) — "the subclasses of X" as a walk of X's subtree,
     * never a scan of every class (UnionSynthesis's inheritance members
     * scanned the whole universe per class per call). */
    public List<String> directSubclasses(String fqn) {
        Map<String, List<String>> index = directSubclasses;
        if (index == null) {
            index = new HashMap<>();
            for (ClassDefinition cd : classes) {
                if (cd == null) {
                    continue;
                }
                // bare and generic heads alike (extends Foo<T> IS a
                // superclass) — the relation isSubtype walks upward
                for (TypeExpression sup : cd.superClasses()) {
                    String head = TypeExpression.rawClassName(sup);
                    if (head != null) {
                        index.computeIfAbsent(head, k -> new ArrayList<>())
                                .add(cd.qualifiedName());
                    }
                }
            }
            directSubclasses = index;
        }
        List<String> subs = index.get(fqn);
        return subs == null ? List.of() : Collections.unmodifiableList(subs);
    }

    /** O(1). Returns {@link ClassDefinition} for {@code fqn}, if any. */
    public Optional<ClassDefinition> findClass(@com.legend.base.Nullable String fqn) {
        if (fqn == null) {
            return Optional.empty();
        }
        ClassDefinition exact = idGet(classes, symbols.resolveId(fqn));
        if (exact != null) {
            return Optional.of(exact);
        }
        // EXACT-FQN ONLY (NAME_RESOLUTION_BUG.md) — see findDatabase.
        return Optional.empty();
    }

    /** O(1). Returns {@link AssociationDefinition} for {@code fqn}, if any. */
    public Optional<AssociationDefinition> findAssociation(String fqn) {
        return Optional.ofNullable(idGet(associations, symbols.resolveId(fqn)));
    }

    /**
     * Resolve an association property on {@code ownerClassFqn}: returns the
     * target-class type of the association end named {@code propName} that is
     * <em>owned by</em> {@code ownerClassFqn}, if any. In an
     * {@code Association(p1: B, p2: A)}, property {@code p1} is declared on the
     * class {@code p2} points at (and vice versa).
     *
     * <p>Association properties are class properties semantically; the
     * {@code MappingNormalizer} consults this so injected per-end association
     * property mappings (Option A; see {@code docs/MAPPING_LEGACY_TO_FUNCTION.md}
     * §5.6.1b) resolve their terminus class. O(1) via the lazily built
     * association-end index (the type checker's hot path).
     */
    public Optional<TypeExpression> findAssociationProperty(String ownerClassFqn,
                                                            String propName) {
        return findAssociationEnd(ownerClassFqn, propName)
                .map(AssociationDefinition.AssociationEndDefinition::targetClass);
    }

    /**
     * The full association END injecting {@code propName} onto
     * {@code ownerClassFqn} (name + target class + multiplicity) — Phase F's
     * lookup-time resolution of association navigation properties
     * (never stored on the class; Property doc §5 discipline 3).
     */
    /**
     * The ASSOCIATION whose end named {@code propName} injects onto
     * {@code ownerClassFqn} — the Phase-H resolver's dispatch key from a
     * navigation to the mapping's AssociationBinding. Linear scan
     * (associations are few; the hot per-end lookup is the indexed
     * {@link #findAssociationEnd}).
     */
    public Optional<AssociationDefinition> findAssociationOf(String ownerClassFqn,
                                                             String propName) {
        // INHERITANCE (real pure): an association end injects onto the
        // named class AND its subclasses (extends-family: AE's 'e' end on
        // A serves B extends A). Nearest class wins; ambiguity stays loud
        // PER LEVEL (the split-brain rule below).
        java.util.Set<String> visited = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<String> level = new java.util.ArrayDeque<>();
        level.add(ownerClassFqn);
        while (!level.isEmpty()) {
            String cls = level.poll();
            if (!visited.add(cls)) {
                continue;
            }
            Optional<AssociationDefinition> hit =
                    findAssociationAtClass(cls, propName);
            if (hit.isPresent()) {
                return hit;
            }
            findClass(cls).ifPresent(cd -> {
                for (var sup : cd.superClasses()) {
                    if (sup instanceof com.legend.protocol.TypeExpression.NameRef nr) {
                        level.add(nr.name());
                    }
                }
            });
        }
        return Optional.empty();
    }

    private Optional<AssociationDefinition> findAssociationAtClass(
            String ownerClassFqn, String propName) {
        java.util.List<AssociationDefinition> hits = new java.util.ArrayList<>();
        for (InjectedEnd e : injectedEnds(ownerClassFqn, propName)) {
            // a self-association naming both ends alike injects twice: one association
            if (hits.isEmpty() || hits.get(hits.size() - 1) != e.association()) {
                hits.add(e.association());
            }
        }
        if (hits.size() > 1) {
            // Two associations injecting the same property name onto one
            // class: first-wins here vs last-wins in the end index was a
            // SPLIT-BRAIN (one association's condition on another's table —
            // silent wrong SQL). Real pure rejects the model; loud.
            throw new com.legend.error.ModelException(
                    com.legend.error.LegendCompileException.Phase.MODEL,
                    "property '" + propName + "' is injected onto class '"
                            + ownerClassFqn + "' by " + hits.size() + " associations ("
                            + hits.stream().map(AssociationDefinition::qualifiedName)
                                    .collect(java.util.stream.Collectors.joining(", "))
                            + "); duplicate association-end names are ambiguous",
                    ownerClassFqn);
        }
        return hits.isEmpty() ? Optional.empty() : Optional.of(hits.get(0));
    }

    /** The end named {@code propName} injected onto {@code ownerClassFqn};
     * with several, the LAST declared (see {@link #findAssociationAtClass},
     * which refuses the ambiguity). */
    public Optional<AssociationDefinition.AssociationEndDefinition> findAssociationEnd(
            String ownerClassFqn, String propName) {
        List<InjectedEnd> ends = injectedEnds(ownerClassFqn, propName);
        return ends.isEmpty() ? Optional.empty() : Optional.of(ends.get(ends.size() - 1).end());
    }

    private List<InjectedEnd> injectedEnds(String ownerClassFqn, String propName) {
        return injectedEnds(ownerClassFqn).getOrDefault(propName, List.of());
    }

    /** The names of the properties associations give {@code ownerClassFqn} itself, less one several give. */
    public List<String> associationProperties(String ownerClassFqn) {
        return injectedEnds(ownerClassFqn).entrySet().stream().filter(e -> e.getValue().size() == 1)
                .map(Map.Entry::getKey).toList();
    }

    private Map<String, List<InjectedEnd>> injectedEnds(String ownerClassFqn) {
        Map<String, Map<String, List<InjectedEnd>>> idx = associationEndsByOwner;
        if (idx == null) {
            idx = new HashMap<>();
            for (AssociationDefinition ad : associations) {
                if (ad == null) continue;
                // each end injects onto the class the OPPOSITE end targets
                indexEnd(idx, ad, ad.property2().targetClass(), ad.property1());
                indexEnd(idx, ad, ad.property1().targetClass(), ad.property2());
            }
            associationEndsByOwner = idx;
        }
        return idx.getOrDefault(ownerClassFqn, Map.of());
    }

    private static void indexEnd(Map<String, Map<String, List<InjectedEnd>>> idx,
            AssociationDefinition ad, TypeExpression ownerRef,
            AssociationDefinition.AssociationEndDefinition end) {
        if (ownerRef instanceof TypeExpression.NameRef n) {
            idx.computeIfAbsent(n.name(), k -> new java.util.LinkedHashMap<>())
                    .computeIfAbsent(end.propertyName(), k -> new ArrayList<>())
                    .add(new InjectedEnd(ad, end));
        }
    }

    /** O(1). Returns {@link EnumDefinition} for {@code fqn}, if any. */
    public Optional<EnumDefinition> findEnum(String fqn) {
        return Optional.ofNullable(idGet(enums, symbols.resolveId(fqn)));
    }

    /** O(1). Returns {@link ProfileDefinition} for {@code fqn}, if any. */
    public Optional<ProfileDefinition> findProfile(String fqn) {
        return Optional.ofNullable(idGet(profiles, symbols.resolveId(fqn)));
    }

    /** O(1). Returns the {@code Measure} element at {@code fqn}, if any. */
    public Optional<com.legend.model.MeasureDefinition> findMeasure(String fqn) {
        return Optional.ofNullable(idGet(measures, symbols.resolveId(fqn)));
    }


    /** O(1). Returns {@link DatabaseDefinition} for {@code fqn}, if any. */
    @Override
    public Optional<DatabaseDefinition> findDatabase(@com.legend.base.Nullable String fqn) {
        if (fqn == null) {
            return Optional.empty();
        }
        DatabaseDefinition exact = idGet(databases, symbols.resolveId(fqn));
        if (exact != null) {
            return Optional.of(exact);
        }
        // EXACT-FQN ONLY (NAME_RESOLUTION_BUG.md): the global suffix scan
        // that resolved a bare name against the whole model bound elements
        // the referring file never imported — silent wrong SQL. A bare
        // name reaching this lookup is an upstream qualification failure
        // and stays a MISS; the caller's error names the reference.
        return Optional.empty();
    }

    /**
     * O(1). Returns the canonical {@link MappingDefinition} (binding table) for
     * {@code fqn}, if any. Populated at Phase F (from a {@code NormalizedModel}).
     */
    public Optional<MappingDefinition> findMapping(String fqn) {
        expandIfWaiting(fqn);
        return Optional.ofNullable(idGet(mappings, symbols.resolveId(fqn)));
    }

    // ====================================================================
    // Expansion on demand (the normalizer on demand, step 1)
    // ====================================================================

    /** Hand the index phase E's waiting expansions (the E-to-F gate): each runs at the first lookup that needs it. */
    public void addExpansions(List<com.legend.model.MappingExpansion> expansions) {
        for (com.legend.model.MappingExpansion x : expansions) {
            waiting.putIfAbsent(x.mappingFqn(), x);
        }
    }

    /** Hand the index every legacy mapping's expansion, run or waiting (the E-to-F gate): the compile route's check
     *  in place reads each mapping's code from it, expanding nothing. */
    public void addRecords(List<com.legend.model.MappingExpansion> all) {
        for (com.legend.model.MappingExpansion x : all) {
            records.putIfAbsent(x.mappingFqn(), x);
        }
    }

    /** Every legacy mapping's expansion, run or waiting, in element order. */
    public java.util.Collection<com.legend.model.MappingExpansion> records() {
        return Collections.unmodifiableCollection(records.values());
    }

    /** Whether {@code mappingFqn}'s functions are an expansion's: a legacy mapping's, written at the first lookup
     *  that needs them. A clean-sheet mapping has no expansion: its functions are the user's own code, lifted into
     *  the model where it is normalized. */
    public boolean expandsOnDemand(String mappingFqn) {
        return records.containsKey(mappingFqn);
    }

    /** Run every waiting expansion now, in element order (a listing of every mapping or function, the compile
     *  route's check of every body). A gap of lite's that keeps a whole mapping from expanding is recorded, raised
     *  again when the mapping is used, and fails nothing here; any other failure is thrown, the first in element
     *  order. */
    public void expandAll() {
        while (!waiting.isEmpty()) {
            String next = waiting.keySet().iterator().next();
            try {
                expandIfWaiting(next);
            } catch (com.legend.error.NotImplementedException gap) {
                // recorded by expandIfWaiting: the mapping is refused when a query needs it
            }
        }
    }

    /** Whether {@code fqn} names a compiled mapping, or one waiting for its expansion (or one whose expansion failed:
     *  it exists, and is refused when used), expanding nothing -- the question of a check that a name is a mapping
     *  (a runtime's, a query's {@code from}), which needs no binding table. */
    public boolean hasMapping(String fqn) {
        return waiting.containsKey(fqn) || failedExpansions.containsKey(fqn)
                || idGet(mappings, symbols.resolveId(fqn)) != null;
    }

    /** The mappings expanded in this index so far, in the order they were. */
    public Set<String> expandedMappings() {
        return Collections.unmodifiableSet(expandedMappings);
    }

    /** The mappings still waiting for their expansion, in element order. */
    public Set<String> waitingMappings() {
        return Collections.unmodifiableSet(waiting.keySet());
    }

    /** The expansions still waiting, in element order: the records phase F checks while they wait. */
    public java.util.Collection<com.legend.model.MappingExpansion> waitingExpansions() {
        return Collections.unmodifiableCollection(waiting.values());
    }

    /** Run {@code mappingFqn}'s waiting expansion, if it has one; a mapping whose expansion failed raises the
     *  failure again. */
    private void expandIfWaiting(String mappingFqn) {
        if (waiting.isEmpty() && failedExpansions.isEmpty()) {
            return;
        }
        RuntimeException failed = failedExpansions.get(mappingFqn);
        if (failed != null) {
            throw failed;
        }
        com.legend.model.MappingExpansion x = waiting.remove(mappingFqn);
        if (x == null) {
            return;
        }
        com.legend.model.MappingExpansion.Expanded e;
        boolean written = false;
        try {
            e = x.expand();
            written = true;
            expandedMappings.add(mappingFqn);
        } catch (com.legend.error.NotImplementedException | com.legend.error.LegendCompileException failure) {
            // a gap of lite's, or a residue's model error: recorded, raised again at every use of the mapping
            failedExpansions.put(mappingFqn, failure);
            expandedMappings.add(mappingFqn);
            throw failure;
        } finally {
            if (!written && !failedExpansions.containsKey(mappingFqn)) {
                // a bug: the mapping waits again, so its next use raises the bug again rather than finding no mapping
                waiting.put(mappingFqn, x);
            }
        }
        // registered as the gate registers a compiled mapping and lifted functions: by name, in order; nothing
        // the class knowledge holds changes, so its indexes stay
        elementOrder.add(intern(e.mapping().qualifiedName()));
        putAtId(mappings, intern(e.mapping().qualifiedName()), e.mapping());
        for (FunctionDefinition fn : e.functions()) {
            elementOrder.add(intern(fn.qualifiedName()));
            appendFunction(fn);
        }
    }

    /** The mapping whose expansion lifts {@code functionName} ({@code <mapping>$<hat>$...}: the reserved sigil
     *  after the mapping's path) expanded first, when it waits. */
    private void expandOwnerOf(String functionName) {
        if (waiting.isEmpty()) {
            return;
        }
        int sigil = functionName.indexOf('$');
        if (sigil > 0) {
            String owner = functionName.substring(0, sigil);
            if (waiting.containsKey(owner)) {
                expandIfWaiting(owner);
            }
        }
    }

    /**
     * O(1). Returns the legacy {@link LegacyMappingDefinition} surface tree for
     * {@code fqn}, if any. Populated only at resolution time (from a
     * {@code ParsedModel}); {@code MappingNormalizer} is the sole consumer.
     */
    public Optional<LegacyMappingDefinition> findLegacyMapping(String fqn) {
        return Optional.ofNullable(idGet(legacyMappings, symbols.resolveId(fqn)));
    }

    /** ARCHIVE a pre-Door-1 mapping surface into a builder rebuilt from a
     * NORMALIZED model (whose element list no longer carries legacy
     * records) — analysis consumers only (static lineage #44); the F+
     * compilation pipeline never reads it. */
    public void retainLegacySurface(LegacyMappingDefinition md) {
        int id = intern(md.qualifiedName());
        elementOrder.add(id);
        putAtId(legacyMappings, id, md);
        legacySetsById = null;
    }

    /** O(1). Returns {@link ServiceDefinition} for {@code fqn}, if any. */
    public Optional<ServiceDefinition> findService(String fqn) {
        return Optional.ofNullable(idGet(services, symbols.resolveId(fqn)));
    }

    /** O(1). Returns the {@code ###Data} element for {@code fqn}, if any. */
    public Optional<com.legend.model.DataDefinition> findData(String fqn) {
        return Optional.ofNullable(idGet(dataElements, symbols.resolveId(fqn)));
    }

    /** O(1). Returns the {@code ###DataSpace} element for {@code fqn}, if any (the graph a Cypher island's
     *  {@code USE} names, docs/CYPHER_STUDY_2026_10_15.md §12.45). */
    public Optional<com.legend.model.DataSpaceDefinition> findDataSpace(String fqn) {
        return Optional.ofNullable(idGet(dataSpaces, symbols.resolveId(fqn)));
    }

    /** O(1). Returns the {@code ###DataQualityValidation} rule for {@code fqn}, if any. */
    public Optional<com.legend.model.DataQualityDefinition> findDataQualityRule(String fqn) {
        return Optional.ofNullable(idGet(dataQualityRules, symbols.resolveId(fqn)));
    }

    /** O(1). Returns {@link RuntimeDefinition} for {@code fqn}, if any. */
    public Optional<RuntimeDefinition> findRuntime(@com.legend.base.Nullable String fqn) {
        if (fqn == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(idGet(runtimes, symbols.resolveId(fqn)));
    }

    /** O(1). Returns {@link ConnectionDefinition} for {@code fqn}, if any. */
    public Optional<ConnectionDefinition> findConnection(String fqn) {
        return Optional.ofNullable(idGet(connections, symbols.resolveId(fqn)));
    }


    /** The Json or Xml model connection {@code fqn} names, if any. */
    public Optional<com.legend.model.ModelConnectionDefinition> findModelConnection(String fqn) {
        return Optional.ofNullable(modelConnections.get(fqn));
    }

    /** The named Json and Xml model connections, in registration order. */
    public java.util.Collection<com.legend.model.ModelConnectionDefinition> modelConnections() {
        return Collections.unmodifiableCollection(modelConnections.values());
    }

    /** The named model chain connections, in registration order. */
    public java.util.Collection<com.legend.model.ModelChainConnectionDefinition> modelChainConnections() {
        return Collections.unmodifiableCollection(modelChainConnections.values());
    }

    /** The relational mappers, in registration order. */
    public java.util.Collection<com.legend.model.RelationalMapperDefinition> relationalMappers() {
        return Collections.unmodifiableCollection(relationalMappers.values());
    }

    /** Whether {@code fqn} names a relational mapper. */
    public boolean isRelationalMapper(String fqn) {
        return relationalMappers.containsKey(fqn);
    }

    /** The execution environment {@code fqn}, if present. */
    public Optional<com.legend.model.ExecutionEnvironmentDefinition> findExecutionEnvironment(String fqn) {
        return Optional.ofNullable(executionEnvironments.get(fqn));
    }

    /** The execution environments, in registration order. */
    public java.util.Collection<com.legend.model.ExecutionEnvironmentDefinition> executionEnvironments() {
        return Collections.unmodifiableCollection(executionEnvironments.values());
    }

    /** The persistences, in registration order. */
    public java.util.Collection<com.legend.model.PersistenceDefinition> persistences() {
        return Collections.unmodifiableCollection(persistences.values());
    }

    /** The persistence contexts, in registration order. */
    public java.util.Collection<com.legend.model.PersistenceContextDefinition> persistenceContexts() {
        return Collections.unmodifiableCollection(persistenceContexts.values());
    }

    /** Whether {@code fqn} names a persistence. */
    public boolean isPersistence(String fqn) {
        return persistences.containsKey(fqn);
    }

    /** Whether {@code fqn} names a binding ({@code ###ExternalFormat}). */
    public boolean isBinding(String fqn) {
        return "Binding".equals(sectionElementKinds.get(fqn));
    }

    /** Whether {@code fqn} names a binding whose content is JSON. */
    public boolean isJsonBinding(String fqn) {
        return jsonBindings.contains(fqn);
    }

    /** The classes binding {@code fqn}'s model unit holds (legend-engine's meta::pure::model::unit::resolve): each
     *  class it includes, and every class of each package it includes (sub-packages too), but those it excludes. */
    public java.util.Set<String> bindingClasses(String fqn) {
        String[] unit = bindingUnits.get(fqn);
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (unit == null) {
            return out;
        }
        for (String include : paths(unit[0])) {
            unitClasses(include, out);
        }
        java.util.Set<String> excluded = new java.util.HashSet<>();
        for (String exclude : paths(unit[1])) {
            unitClasses(exclude, excluded);
        }
        out.removeAll(excluded);
        return out;
    }

    private static List<String> paths(String joined) {
        return joined.isEmpty() ? List.of() : List.of(joined.split(","));
    }

    /** {@code path}'s classes: the class it names, or every class under the package it names (a sub-package's too:
     *  each class's packages, its own and each one above it, are walked). */
    private void unitClasses(String path, java.util.Set<String> out) {
        if (findClass(path).isPresent()) {
            out.add(path);
            return;
        }
        classes().forEach(c -> {
            for (String pkg = com.legend.protocol.Protocol.splitFqn(c.qualifiedName())[0]; !pkg.isEmpty();
                    pkg = com.legend.protocol.Protocol.splitFqn(pkg)[0]) {
                if (pkg.equals(path)) {
                    out.add(c.qualifiedName());
                    return;
                }
            }
        });
    }

    /** Whether {@code fqn} names a MODEL-store connection (Json/Xml/
     *  ModelChain) — a defined connection that carries no database type. */
    public boolean isModelConnection(String fqn) {
        return modelConnections.containsKey(fqn)
                || modelChainConnections.containsKey(fqn)
                || foreignConnections.contains(fqn);
    }

    public java.util.Optional<com.legend.model.ModelChainConnectionDefinition> findModelChainConnection(String fqn) {
        return java.util.Optional.ofNullable(modelChainConnections.get(fqn));
    }

    /**
     * O(1). Returns all {@link Function} overloads for {@code fqn}.
     * Empty list if none are declared. The list is unmodifiable.
     */
    public List<Function> findFunction(String fqn) {
        expandOwnerOf(fqn);
        List<Function> hit = idGet(functions, symbols.resolveId(fqn));
        return hit == null ? List.of() : Collections.unmodifiableList(hit);
    }

    /** The overloads whose engine signature id is exactly {@code qualifiedId}
     * ({@code meta::pure::functions::boolean::and_Boolean_1__Boolean_1__Boolean_1_}):
     * an exact key, never a name cut apart. Empty if none. */
    public List<Function> findFunctionById(String qualifiedId) {
        expandOwnerOf(qualifiedId);
        List<Function> hit = functionsById.get(qualifiedId);
        return hit == null ? List.of() : Collections.unmodifiableList(hit);
    }

    /** Whether some registered function's engine signature id is exactly {@code qualifiedId}. */
    public boolean hasFunctionId(String qualifiedId) {
        expandOwnerOf(qualifiedId);
        return functionsById.containsKey(qualifiedId);
    }

    // ====================================================================
    // Nested lookups
    // ====================================================================

    /**
     * O(1). Returns the {@link FilterDefinition} named {@code filterName}
     * inside database {@code dbFqn}, if any. Looks across both
     * {@code filters} and {@code multiGrainFilters} (the shapes are
     * structurally identical).
     */
    public Optional<FilterDefinition> findFilter(@com.legend.base.Nullable String dbFqn,
            String filterName) {
        return findFilter(dbFqn, filterName, null);
    }

    /** Include-closure aware, mirroring {@link #findJoin}: an including
     * database resolves the included database's filters. Own wins. */
    private Optional<FilterDefinition> findFilter(@com.legend.base.Nullable String dbFqn,
            String filterName, java.util.@com.legend.base.Nullable Set<String> seen) {
        if (dbFqn == null) {
            return Optional.empty();
        }
        if (seen != null && !seen.add(dbFqn)) {
            return Optional.empty();
        }
        int id = symbols.resolveId(dbFqn);
        if (id == SymbolTable.UNRESOLVED) return Optional.empty();
        Map<String, FilterDefinition> byName = filtersByDb.get(id);
        FilterDefinition own = byName == null ? null : byName.get(filterName);
        if (own != null) {
            return Optional.of(own);
        }
        DatabaseDefinition db = findDatabase(dbFqn).orElse(null);
        if (db != null && !db.includes().isEmpty()) {
            java.util.Set<String> walked = walking(dbFqn, seen);
            for (String inc : db.includes()) {
                Optional<FilterDefinition> hit = findFilter(inc, filterName, walked);
                if (hit.isPresent()) {
                    return hit;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * O(1). Returns the {@link JoinDefinition} named {@code joinName}
     * inside database {@code dbFqn}, if any.
     */
    public Optional<JoinDefinition> findJoin(@com.legend.base.Nullable String dbFqn,
            String joinName) {
        IndexedJoin join = dbFqn == null ? null : indexedJoin(dbFqn, joinName, null);
        return join == null ? Optional.empty() : Optional.of(join.definition());
    }

    /** {@link #findJoin}, with what the join's condition reads; null where there is none. */
    public @com.legend.base.Nullable IndexedJoin indexedJoin(String dbFqn, String joinName) {
        return indexedJoin(dbFqn, joinName, null);
    }

    /**
     * A join, and what its condition reads, found once, where its database declares it. {@code tables}: each table a
     * column of it names, as spelled, once, in reading order. {@code target}: whether it has a {@code {target}}.
     * {@code navigates}: whether it navigates another join.
     */
    public record IndexedJoin(JoinDefinition definition, List<String> tables, boolean target, boolean navigates) {
        public static IndexedJoin of(JoinDefinition join) {
            List<String> tables = new ArrayList<>(2);
            boolean target = false;
            boolean navigates = false;
            for (com.legend.model.RelationalOperation op : join.operation().descendants()) {
                if (op instanceof com.legend.model.RelationalOperation.ColumnRef cr) {
                    if (!tables.contains(cr.table())) {
                        tables.add(cr.table());
                    }
                } else {
                    target |= op instanceof com.legend.model.RelationalOperation.TargetColumnRef;
                    navigates |= op instanceof com.legend.model.RelationalOperation.JoinNavigation;
                }
            }
            return new IndexedJoin(join, tables, target, navigates);
        }

        /** The join's condition as its database writes it. */
        public com.legend.model.RelationalOperation on() {
            return definition.operation();
        }

        /** The one table it reads beside {@code table}; null where it reads no other, or several. */
        public @com.legend.base.Nullable String beside(@com.legend.base.Nullable String table) {
            String only = null;
            for (String read : tables) {
                if (!read.equals(table)) {
                    if (only != null) {
                        return null;
                    }
                    only = read;
                }
            }
            return only;
        }

        /** The table it leads to from {@code table}: {@code table} again for a {@code {target}}, else the one other
         *  it reads. Null where it reads no other, or several, and where it navigates another join. */
        public @com.legend.base.Nullable String landsOn(@com.legend.base.Nullable String table) {
            return navigates ? null : target ? table : beside(table);
        }
    }

    /** Include-closure aware (real Legend: Database MyDb ( include db )
     * resolves db's joins — the store-substitution corpus family,
     * testSubtypeMapping.pure:170-172). Own definitions win. */
    private @com.legend.base.Nullable IndexedJoin indexedJoin(String dbFqn, String joinName,
            java.util.@com.legend.base.Nullable Set<String> seen) {
        if (seen != null && !seen.add(dbFqn)) {
            return null;
        }
        int id = symbols.resolveId(dbFqn);
        if (id == SymbolTable.UNRESOLVED) {
            // EXACT-FQN ONLY (NAME_RESOLUTION_BUG.md) — see findDatabase.
            return null;
        }
        Map<String, IndexedJoin> byName = joinsByDb.get(id);
        IndexedJoin own = byName == null ? null : byName.get(joinName);
        if (own != null) {
            return own;
        }
        DatabaseDefinition db = findDatabase(dbFqn).orElse(null);
        if (db != null && !db.includes().isEmpty()) {
            java.util.Set<String> walked = walking(dbFqn, seen);
            for (String inc : db.includes()) {
                IndexedJoin hit = indexedJoin(inc, joinName, walked);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    /** Whether some database declares a view {@code name} may name ({@link #findView}): most names are tables'. */
    public boolean mayNameAView(String name) {
        return viewSpellings.contains(name);
    }

    /**
     * O(1). Returns the {@link ViewDefinition} named {@code viewName}
     * inside database {@code dbFqn}, if any. Matches both bare names
     * (top-level views) and {@code SCHEMA.NAME} dotted forms
     * (per-schema views). Used by the normalizer to detect when a
     * {@code ~mainTable [DB] X} reference resolves to a view rather
     * than a table.
     */
    @Override
    public Optional<ViewDefinition> findView(String dbFqn, String viewName) {
        return indexedView(dbFqn, viewName, null).map(IndexedView::definition);
    }

    /** The TABLE {@code name} reached from {@code dbFqn} through the include
     *  closure (own first), with its declared columns — the one lookup behind
     *  every store fact read off a column (a view's signature, a column's
     *  relational type). The table of the store that has the name
     *  ({@link #findDatasetOwner}): none where that is an ingest's materialized view, which has no table, whatever a
     *  later store declares by the name. */
    @Override
    public Optional<DatabaseDefinition.TableDefinition> findTableDefinition(String dbFqn,
            String name) {
        Optional<DatabaseDefinition.TableDefinition> own = findOwnTableDefinition(dbFqn, name);
        return own.isPresent() ? own : findDatasetOwner(dbFqn, name).flatMap(owner -> findOwnTableDefinition(owner, name));
    }

    /** The table named by its bare parts ({@link TableIndex#find(String, String)}) reached from {@code dbFqn}
     *  through the include closure, own first. */
    private Optional<DatabaseDefinition.TableDefinition> findTablePart(String dbFqn,
            @com.legend.base.Nullable String schema, String table, java.util.Set<String> seen) {
        if (!seen.add(dbFqn)) {
            return Optional.empty();
        }
        DatabaseDefinition db = findDatabase(dbFqn).orElse(null);
        if (db == null) {
            return Optional.empty();
        }
        TableIndex tables = tablesByDb.get(symbols.resolveId(dbFqn));
        DatabaseDefinition.TableDefinition own = tables == null ? null : tables.find(schema, table);
        if (own != null) {
            return Optional.of(own);
        }
        for (String inc : db.includes()) {
            Optional<DatabaseDefinition.TableDefinition> hit = findTablePart(inc, schema, table, seen);
            if (hit.isPresent()) {
                return hit;
            }
        }
        return Optional.empty();
    }

    /** The TABLE {@code name} declared in database {@code dbFqn} itself (its
     *  includes not consulted), by {@link TableIndex}'s spelling rules. */
    @Override
    public Optional<DatabaseDefinition.TableDefinition> findOwnTableDefinition(String dbFqn, String name) {
        TableIndex tables = tablesByDb.get(symbols.resolveId(dbFqn));
        return tables == null ? Optional.empty() : Optional.ofNullable(tables.find(name));
    }

    /** {@link #findView} by schema and name: the {@code default} schema (or
     *  none) is the bare spelling, any other schema the dotted one. */
    public Optional<ViewDefinition> findView(String dbFqn, @com.legend.base.Nullable String schema,
            String viewName) {
        return findView(dbFqn, schema == null || "default".equals(schema)
                ? viewName : schema + "." + viewName);
    }

    /** A view with the spelling the index gave it. */
    public record IndexedView(ViewDefinition definition, ViewLift lift) {
    }

    /** The views {@code dbFqn} itself declares (no include closure), in
     *  declaration order: top-level views, then each schema's. */
    public List<IndexedView> viewsOf(String dbFqn) {
        int id = symbols.resolveId(dbFqn);
        return id == SymbolTable.UNRESOLVED ? List.of()
                : viewsInOrder.getOrDefault(id, List.of());
    }

    /**
     * THE view's MAIN TABLE, a store fact read off the view's column mappings and the database's joins: ONE rule,
     * both upstream compilers' ({@code compiler.element.ViewRecord#mainTable}, where it is written out), which the
     * normalizer's relation body, the lineage's tree seed and the test-data generator's root all read here. A view
     * with no root, or with more than one, is the model's error, the view's record's. Until 2026-12-20 this was a
     * rule of lite's own (the one table the non-join columns read; a join-only view's from its first join), which
     * refused a view both compilers compile (one column reading two tables) and compiled one both refuse (a join
     * column whose chain does not start at the root).
     */
    public String viewMainTable(String dbFqn, ViewDefinition view) {
        return com.legend.compiler.element.ViewRecord.mainTable(this, dbFqn, view);
    }

    /** A view's lift identity: the OWNING database of the include closure
     *  and the lift's own spelling (a schema view {@code SCHEMA.NAME}, a
     *  top-level view bare) — what {@code #>{db.<spelling>}#} names it by and
     *  what its lifted function is named by (E.5, {@code <owner>$view$<spelling>}). */
    public record ViewLift(String ownerDb, String spelling) {
        public String fqn() {
            return SynthFqn.view(ownerDb, spelling);
        }
    }

    /** The view reached as {@code viewName} from {@code dbFqn} (include
     *  closure, like {@link #findTable}), whatever spelling reached it. */
    public Optional<ViewLift> viewLift(String dbFqn, String viewName) {
        return indexedView(dbFqn, viewName, null).map(IndexedView::lift);
    }

    /** Include-closure aware, mirroring {@link #findJoin}: an including
     * database resolves the included database's views. Own wins. */
    private Optional<IndexedView> indexedView(String dbFqn, String viewName,
            java.util.@com.legend.base.Nullable Set<String> seen) {
        if (seen == null && dbFqn != null && !viewSpellings.contains(viewName)) {
            // no database declares a view so spelled: the walk below would find none (a null database still goes
            // the walk's way, to its refusal)
            return Optional.empty();
        }
        if (seen != null && !seen.add(dbFqn)) {
            return Optional.empty();
        }
        int id = symbols.resolveId(dbFqn);
        if (id == SymbolTable.UNRESOLVED) return Optional.empty();
        Map<String, IndexedView> byName = viewsByDb.get(id);
        IndexedView own = byName == null ? null : byName.get(viewName);
        if (own != null) {
            return Optional.of(own);
        }
        DatabaseDefinition db = findDatabase(dbFqn).orElse(null);
        if (db != null && !db.includes().isEmpty()) {
            java.util.Set<String> walked = walking(dbFqn, seen);
            for (String inc : db.includes()) {
                Optional<IndexedView> hit = indexedView(inc, viewName, walked);
                if (hit.isPresent()) {
                    return hit;
                }
            }
        }
        return Optional.empty();
    }

    /** The databases an include walk from {@code dbFqn} has been to: {@code seen}, or, on the walk's first step into
     *  includes (null), a set of {@code dbFqn} alone. A lookup the database's own definitions answer builds no set:
     *  a set each lookup was a measured share of reading a large model in the browser's module (2026-12-16,
     *  docs/records/pmcd-json-speed-2026-12-15/). */
    private static java.util.Set<String> walking(@com.legend.base.Nullable String dbFqn,
            java.util.@com.legend.base.Nullable Set<String> seen) {
        if (seen != null) {
            return seen;
        }
        java.util.Set<String> first = new java.util.HashSet<>();
        first.add(dbFqn);
        return first;
    }

    // ====================================================================
    // Iteration accessors — REGISTRATION order (element-list order per
    // batch, batches in add order), never the symbol table's id order
    // ====================================================================

    private <T> Stream<T> inOrder(ArrayList<T> slots) {
        return elementOrder.ids().mapToObj(id -> idGet(slots, id)).filter(Objects::nonNull);
    }

    /** Whether {@code fqn} names a REGISTERED element of this model — the
     * symbol table's id and the registration order, no scan (the name
     * resolver's existence question, asked per candidate name). */
    public boolean hasElement(String fqn) {
        return elementOrder.contains(symbols.resolveId(fqn));
    }

    /** All {@link ClassDefinition}s in ingest order. Sparse slots filtered out. */
    public Stream<ClassDefinition> classes() {
        return inOrder(classes);
    }

    /** Those of {@code names} that are classes of this model, in the order {@link #classes()} gives them. */
    public Stream<String> classesInOrder(java.util.Collection<String> names) {
        return elementOrder.inOrder(names.stream().mapToInt(symbols::resolveId)
                .filter(id -> idGet(classes, id) != null)).mapToObj(symbols::nameOf);
    }

    /** All {@link AssociationDefinition}s in ingest order. */
    public Stream<AssociationDefinition> associations() {
        return inOrder(associations);
    }

    /** All function overloads (user + Phase-E lifted) in ingest order: every waiting mapping expanded first. */
    public Stream<Function> functions() {
        expandAll();
        return functionsSoFar();
    }

    /** The function overloads indexed so far, in ingest order, expanding nothing: a waiting mapping's realizing
     *  functions are not among them (the element names, the declaration table, phase F's integrity check -- none of
     *  which reads a mapping's functions). */
    public Stream<Function> functionsSoFar() {
        return inOrder(functions).flatMap(List::stream);
    }

    /** All {@link DatabaseDefinition}s in ingest order. */
    public Stream<DatabaseDefinition> databases() {
        return inOrder(databases);
    }

    /** All {@code ###DataProduct} data products in ingest order. */
    public Stream<com.legend.model.DataProductDefinition> dataProducts() {
        return inOrder(dataProducts);
    }

    /** All {@code ###DataQualityValidation} rules in ingest order. */
    public Stream<com.legend.model.DataQualityDefinition> dataQualityRules() {
        return inOrder(dataQualityRules);
    }

    /** All {@code ###Data} elements in ingest order. */
    public Stream<com.legend.model.DataDefinition> dataElements() {
        return inOrder(dataElements);
    }

    /** All canonical {@link MappingDefinition}s in ingest order (Phase F): every waiting mapping expanded first. */
    public Stream<MappingDefinition> mappings() {
        expandAll();
        return mappingsSoFar();
    }

    /** The compiled mappings indexed so far, expanding nothing (phase F's integrity check: a waiting mapping's record
     *  was checked in phase E). */
    public Stream<MappingDefinition> mappingsSoFar() {
        return inOrder(mappings);
    }

    /** All legacy {@link LegacyMappingDefinition}s in ingest order (resolution time). */
    public Stream<LegacyMappingDefinition> legacyMappings() {
        return inOrder(legacyMappings);
    }

    /** Every legacy mapping's set whose effective id is {@code setId}, with its mapping: the mappings in ingest order,
     *  each one's sets in its own order. A lookup ({@link #legacySetsById}), not a scan. */
    public List<LegacySet> legacySetsWithId(String setId) {
        Map<String, List<LegacySet>> idx = legacySetsById;
        if (idx == null) {
            Map<String, List<LegacySet>> built = new HashMap<>();
            legacyMappings().forEach(m -> {
                for (ClassMapping cm : m.classMappings()) {
                    built.computeIfAbsent(com.legend.model.SetId.of(cm), k -> new ArrayList<>())
                            .add(new LegacySet(m, cm));
                }
            });
            idx = built;
            legacySetsById = idx;
        }
        return idx.getOrDefault(setId, List.of());
    }

    /** All {@link EnumDefinition}s in ingest order. */
    public Stream<EnumDefinition> enums() {
        return inOrder(enums);
    }

    /** All Measure elements in ingest order. */
    public Stream<com.legend.model.MeasureDefinition> measures() {
        return inOrder(measures);
    }

    /** All {@link RuntimeDefinition}s in ingest order. */
    public Stream<RuntimeDefinition> runtimes() {
        return inOrder(runtimes);
    }

    /** All {@link ServiceDefinition}s in ingest order (the integrity pass's references). */
    public Stream<ServiceDefinition> services() {
        return inOrder(services);
    }

    /** O(1). Returns the {@code ###Lakehouse} ingest for {@code fqn}, if any (its database is
     *  {@link #findDatabase}'s, under the same name). */
    public Optional<com.legend.model.IngestDefinition> findIngest(String fqn) {
        return Optional.ofNullable(idGet(ingests, symbols.resolveId(fqn)));
    }

    /** All ingests in ingest order. */
    public Stream<com.legend.model.IngestDefinition> ingests() {
        return inOrder(ingests);
    }

    /** O(1). Returns the {@code ###Lakehouse} deployment for {@code fqn}, if any. */
    public Optional<com.legend.model.DeploymentDefinition> findDeployment(String fqn) {
        return Optional.ofNullable(idGet(deployments, symbols.resolveId(fqn)));
    }

    /** O(1). Returns the {@code ###DataProduct} data product for {@code fqn}, if any. */
    public Optional<com.legend.model.DataProductDefinition> findDataProduct(String fqn) {
        return Optional.ofNullable(idGet(dataProducts, symbols.resolveId(fqn)));
    }

    /** All deployments in ingest order. */
    public Stream<com.legend.model.DeploymentDefinition> deployments() {
        return inOrder(deployments);
    }

    /** Each ingest whose database could not be made, and why. */
    public java.util.Map<String, String> ingestErrors() {
        return java.util.Collections.unmodifiableMap(ingestErrors);
    }

    /** All data spaces in ingest order (the integrity pass's references). */
    public Stream<com.legend.model.DataSpaceDefinition> dataSpaces() {
        return inOrder(dataSpaces);
    }

    /** All registered relational connections in ingest order, a runtime's hoisted inline ones among them. */
    public Stream<ConnectionDefinition> connections() {
        return inOrder(connections);
    }

    /** The ELEMENT's own import scope, else the model-wide one — store
     * refs inside a mapping resolve through the section that declared it. */
    public ImportScope importsOf(String elementKey) {
        return elementImports.getOrDefault(elementKey, imports);
    }

    /** Registered database by EXACT FQN only (no simple-name leniency) —
     * the import-scope qualification's membership probe. */
    public boolean hasDatabaseExact(String fqn) {
        return idGet(databases, symbols.resolveId(fqn)) != null;
    }

    /** {@link ImportScope} carried through from {@link ParsedModel#imports()}. */
    public ImportScope imports() {
        return imports;
    }

    /**
     * Symbol table escape hatch for callers that want id-based APIs
     * (e.g. a future compiled-graph layer above this AST layer). The
     * normalizer and other AST-level consumers should not need this.
     */
    public SymbolTable symbols() {
        return symbols;
    }
}
