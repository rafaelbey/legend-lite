package com.legend.compiler.element;

import com.legend.protocol.DerivedPropertyDefinition;

import com.legend.protocol.ConstraintDefinition;

import com.legend.protocol.ParameterDefinition;

import com.legend.compiler.ModelBuilder;
import com.legend.compiler.SynthFqn;
import com.legend.model.ClassDefinition;
import com.legend.model.Function;
import com.legend.model.MappingDefinition;
import com.legend.protocol.Realization;

import java.util.List;

/**
 * THE eager reference-safety pass (F.a + F.b unified): every reference a model
 * element makes — type names, realizing functions, mapping bindings,
 * association ends — must exist (and, for behavior hats, have the right
 * structural shape), checked ONCE, whole-model, at context construction. An
 * invalid model never becomes a queryable context, even if nothing ever
 * demands the bad element. Knowledge-level only: classification and symbol
 * lookups, no {@code Typed*} materialization; bodies are Phase G.
 *
 * <p>ONE pass because these checks share their nature (dangling references),
 * their time (construction), and their input (the whole model) — previously
 * scattered across a lazy check inside the class compiler (which missed
 * undemanded elements entirely — found by the pipeline stage-failure suite)
 * and a separate mapping-binding walk.
 */
final class ModelIntegrity {

    private ModelIntegrity() {
    }

    static void check(ModelBuilder model, TypeClassifier classifier, FunctionCompiler functions) {
        check(model, classifier, functions, null, null);
    }

    /** TOLERANT variant (module compile): a non-null {@code wallSink}
     * collects EVERY failing element's first error line in one pass instead
     * of throwing on the first — the caller drops them and re-runs.
     *
     * <p>{@code prior}: a layer already checked on its own (the boot layer,
     * once per process). Its elements' OWN checks are not repeated — nothing
     * a graph adds can change them (a graph element shadowing a boot FQN is
     * a duplicate, reported below) — while every check that spans the two
     * layers still runs: duplicate element names, a graph function repeating
     * a boot signature, and every graph element's references into the boot
     * layer. */
    static void check(ModelBuilder model, TypeClassifier classifier,
            FunctionCompiler functions,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink,
            PureModelContext.@com.legend.base.Nullable CheckedLayer prior) {
        java.util.function.Predicate<Object> fresh = prior == null ? el -> true
                : el -> !prior.contains(el);
        // D6b: element-identity first. A layer's own duplicates were refused
        // before Phase E read the index (Compiler.normalizeLayer); what is
        // new here is a graph element shadowing a boot FQN, recorded when the
        // boot layer's elements joined this index at the gate (2026-10-11)
        refuseDuplicates(model, wallSink);
        // an ingest whose database could not be made (LITE-DESIGN-lakehouse: the design's checks, a dataset's table
        // read): its reason, under its name
        model.ingestErrors().forEach((fqn, msg) -> withElement(fqn, () -> {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, msg);
        }, wallSink));
        model.ingests().filter(fresh).forEach(ingest -> withElement(ingest.qualifiedName(), () -> {
            requireWrittenAnnotations(ingest.ingest().stereotypes(), ingest.ingest().taggedValues(), model);
            String attributes = ingest.ingest().batchAttributesType();
            if (attributes != null && model.findClass(attributes).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("class", attributes));
            }
            ingest.ingest().datasets().stream().filter(ingest::keepsBusinessDates).map(ingest::businessDates).filter(
                    com.legend.model.IngestDefinition.BusinessDates::ofTheBatch).forEach(holds -> requireADay(ingest,
                            holds.from(), java.util.Objects.requireNonNull(attributes), model));
        }, wallSink));
        model.classes().filter(fresh).forEach(cd -> withElement(cd.qualifiedName(),
                () -> checkClass(cd, classifier, functions, model), wallSink));
        checkInheritanceAcyclic(model, classifier, wallSink, fresh);
        // a function's wall is under its KEY, its id (ParsedModel.keyOf): the
        // overload the signature belongs to, with its own file and position
        // the functions indexed so far, expanding nothing: a mapping waiting for its expansion lifts functions whose
        // signatures are the mapping's own classes and associations, which its record checked in phase E (the
        // normalizer on demand)
        List<Function> freshFunctions = model.functionsSoFar().filter(fresh).toList();
        List<com.legend.model.FunctionId> functionIds = new java.util.ArrayList<>(freshFunctions.size());
        for (Function f : freshFunctions) {
            com.legend.model.FunctionId id = com.legend.model.FunctionId.of(f);
            functionIds.add(id);
            withElement(id.qualified(), () -> checkFunction(f, classifier, model), wallSink);
        }
        // a mapping waiting for its expansion: each class it maps is a type, as the signature of the function its
        // expansion lifts for the class (`(): <class>[*]`) names it -- checkFunction's own refusal, where the lifted
        // function's check stood before the expansion waited
        for (com.legend.model.MappingExpansion waiting : model.waitingExpansions()) {
            withElement(waiting.mappingFqn(), () -> {
                for (String mapped : waiting.mappedClasses()) {
                    classifier.classify(com.legend.protocol.TypeExpression.nameRef(mapped), List.of());
                }
            }, wallSink);
        }
        checkDuplicateSignatures(freshFunctions, functionIds, wallSink,
                prior == null ? java.util.Set.of() : prior.signatureKeys());
        model.associations().filter(fresh).forEach(a -> withElement(a.qualifiedName(), () -> {
            classifier.classify(a.property1().targetClass(), List.of());
            classifier.classify(a.property2().targetClass(), List.of());
            classifier.requireArguments(a.property1().targetClass(), List.of());
            classifier.requireArguments(a.property2().targetClass(), List.of());
            // each end is a class, and neither is Any (legend-engine's AssociationCompilerExtension, its second pass:
            // context.resolveClass of each end, then "Associations to Any are not allowed"; legend-pure refuses both
            // too, an end that is no class in its own words, Any by its rule of repositories)
            for (com.legend.protocol.TypeExpression end : List.of(a.property1().targetClass(),
                    a.property2().targetClass())) {
                String head = TypeClassifier.headFqn(end);
                if (!(classifier.findType(head).orElse(null)
                        instanceof com.legend.compiler.element.type.Type.ClassType)) {
                    throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                            com.legend.error.CompileKind.MISSING, List.of("class", head));
                }
            }
            if (TypeClassifier.headFqn(a.property1().targetClass()).equals(
                    com.legend.compiler.element.type.PlatformTypes.ANY)
                    || TypeClassifier.headFqn(a.property2().targetClass()).equals(
                            com.legend.compiler.element.type.PlatformTypes.ANY)) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.ASSOCIATION_TO_ANY, List.of(a.qualifiedName()));
            }
            requireAnnotations(a.stereotypes(), a.taggedValues(), model);
            requireAnnotations(a.property1().stereotypes(), a.property1().taggedValues(), model);
            requireAnnotations(a.property2().stereotypes(), a.property2().taggedValues(), model);
            for (DerivedPropertyDefinition dp : a.derivedProperties()) {
                requireWrittenAnnotations(dp.stereotypes(), dp.taggedValues(), model);
            }
        }, wallSink));
        // the property-graph profile's rule over the edge classes (docs/CYPHER_STUDY_2026_10_15.md §5.6): a
        // misdeclared edge is its class's error, one wall per class (the error names the class declaring the
        // fault, which an inherited one may be: its own wall then)
        if (GraphEdges.applied(model.classes(), model.associations())) {
            GraphEdges.Source graphSource = GraphEdges.sourceOf(model);
            GraphEdges.Index graphIndex = GraphEdges.Index.of(graphSource);
            model.classes().filter(fresh).filter(cd -> !cd.isNative()).forEach(cd -> withElement(cd.qualifiedName(),
                    () -> GraphEdges.readOne(graphSource, graphIndex, cd), wallSink));
        }
        model.enums().filter(fresh).forEach(ed -> withElement(ed.qualifiedName(), () -> {
            checkEnum(ed);
            requireAnnotations(ed.stereotypes(), ed.taggedValues(), model);
            for (com.legend.model.EnumDefinition.ValueAnnotations va : ed.valueAnnotations()) {
                requireAnnotations(va.stereotypes(), va.taggedValues(), model);
            }
        }, wallSink));
        model.databases().filter(fresh).forEach(db -> withElement(db.qualifiedName(),
                () -> checkDatabase(db, model), wallSink));
        model.mappingsSoFar().filter(fresh).forEach(md -> withElement(md.qualifiedName(),
                () -> checkMapping(md, model, classifier, functions), wallSink));
        // a mapping's tests (legend-engine's rules of them; legend-pure has no mapping test),
        // and its relation-function sets' functions
        model.legacyMappings().filter(fresh).forEach(md -> withElement(md.qualifiedName(), () -> {
            checkRelationFunctionSets(md, model);
            checkMappingTests(md.tests(), model);
        }, wallSink));
        // a mapping waiting for its expansion: what checkMapping asks of a compiled one that is not tautological for
        // the functions its expansion lifts -- its includes' stores, and that every type it maps is a class
        for (com.legend.model.MappingExpansion waiting : model.waitingExpansions()) {
            withElement(waiting.mappingFqn(), () -> checkWaitingMapping(waiting, model, classifier), wallSink);
        }
        // the elements that only NAME others (2026-10-21, ReferenceIntegrityTest): each name is an element of its
        // kind, as legend-engine's compiler resolves them (PureModel.getMapping / getRuntime / getConnection /
        // getStore, its own words). Not a connection's store: the engine gives a relational connection naming a
        // database it has not an empty one (HelperRelationalDatabaseConnectionBuilder.addDatabaseConnectionProperties;
        // 2026-10-21, the independent audit: lite refused it)
        model.runtimes().filter(fresh).forEach(rt -> withElement(rt.qualifiedName(),
                () -> checkRuntime(rt, model), wallSink));
        // a model connection's class and a model chain connection's mappings, as legend-engine resolves them
        // (HelperConnectionBuilder: context.resolveClass, context.resolveMapping, its own words); legend-pure has no
        // such grammar, so the rule holds on every edition
        model.modelConnections().stream().filter(fresh).forEach(mc -> withElement(mc.qualifiedName(), () -> {
            if (model.findClass(mc.className()).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("class", mc.className()));
            }
        }, wallSink));
        model.modelChainConnections().stream().filter(fresh).forEach(mcc -> withElement(mcc.qualifiedName(), () -> {
            for (String mapping : mcc.mappings()) {
                requireMapping(mapping, model);
            }
        }, wallSink));
        model.connections().filter(fresh).forEach(cd -> withElement(cd.qualifiedName(), () -> {
            checkGenerationFeatures(cd);
            checkRelationalMapperRefs(cd, model);
        }, wallSink));
        // a relational mapper's pointers (legend-engine's RelationalCompilerExtension, its third pass); legend-pure has
        // no such element, so the rule holds on every edition
        model.relationalMappers().stream().filter(fresh).forEach(rm -> withElement(rm.qualifiedName(),
                () -> checkRelationalMapper(rm, model), wallSink));
        model.services().filter(fresh).forEach(sv -> withElement(sv.qualifiedName(),
                () -> checkService(sv, model), wallSink));
        model.executionEnvironments().stream().filter(fresh).forEach(ee -> withElement(ee.qualifiedName(),
                () -> checkExecutionEnvironment(ee, model), wallSink));
        // a persistence's and a persistence context's pointers and fields (legend-engine's PersistenceCompilerExtension,
        // its second pass); legend-pure has no such element, so the rules hold on every edition
        model.persistences().stream().filter(fresh).forEach(pe -> withElement(pe.qualifiedName(),
                () -> checkPersistence(pe, model), wallSink));
        model.persistenceContexts().stream().filter(fresh).forEach(pc -> withElement(pc.qualifiedName(),
                () -> checkPersistenceContext(pc, model), wallSink));
        // a data element's data (legend-engine's DataElementCompilerExtension and EmbeddedDataCompilerHelper; legend-pure
        // has no data element, so every edition holds them); a model store's instances are typed by the type-checker
        model.dataElements().filter(fresh).forEach(dd -> withElement(dd.qualifiedName(),
                () -> checkData(dd, model), wallSink));
        model.dataSpaces().filter(fresh).forEach(ds -> withElement(ds.qualifiedName(), () -> {
            for (com.legend.model.DataSpaceDefinition.ExecutionContext ec : ds.executionContexts()) {
                requireMapping(ec.mapping(), model);
                requireProvider(ec.mappingProvider(), model);
                requireRuntime(ec.defaultRuntime(), model);
            }
        }, wallSink));
    }

    private static void checkRuntime(com.legend.model.RuntimeDefinition rt, ModelBuilder model) {
        for (String mapping : rt.mappings()) {
            requireMapping(mapping, model);
        }
        // a Json model connection written in place names a class (its other inline connections are the index's,
        // checked as connections)
        for (com.legend.model.JsonModelConnection json : rt.jsonConnections()) {
            if (model.findClass(json.className()).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("class", json.className()));
            }
        }
        for (java.util.Map.Entry<String, List<String>> binding : rt.connectionBindings().entrySet()) {
            requireStore(binding.getKey(), model);
            for (String connection : binding.getValue()) {
                if (model.findConnection(connection).isEmpty() && !model.isModelConnection(connection)
                        && !model.hasElement(connection)) {
                    throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, com.legend.error.CompileKind.MISSING,
                            List.of("connection", connection));
                }
            }
        }
        // one connection a store, but the model store's (HelperRuntimeBuilder.buildEngineRuntime at the pin, once every
        // connection is built, from connections: and from connectionStores: alike; legend-pure has no runtime grammar)
        for (java.util.Map.Entry<String, List<String>> binding : rt.connectionBindings().entrySet()) {
            if (binding.getValue().size() > 1 && !"ModelStore".equals(binding.getKey())) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.RUNTIME_STORE_CONNECTIONS, List.of(
                                String.valueOf(binding.getValue().size()),
                                com.legend.protocol.Protocol.splitFqn(binding.getKey())[1]));
            }
        }
    }

    /** The features a relational connection's query generation configuration enables or disables, each one
     *  legend-engine knows (HelperRelationalDatabaseConnectionBuilder at the pin, its words; the features its
     *  knownGenerationFeatures() lists, read off the running engine, 2026-12-20). legend-pure has no connection
     *  grammar, so the rule holds on every edition. */
    private static void checkGenerationFeatures(com.legend.model.ConnectionDefinition cd) {
        com.legend.model.ConnectionDefinition.GenerationFeatures features = cd.generationFeatures();
        for (String feature : features.enabled()) {
            if (!com.legend.model.ConnectionDefinition.GenerationFeatures.KNOWN.contains(feature)) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.GENERATION_FEATURE_UNKNOWN, List.of(feature,
                                String.join(", ", com.legend.model.ConnectionDefinition.GenerationFeatures.KNOWN)));
            }
        }
        for (String feature : features.disabled()) {
            if (!com.legend.model.ConnectionDefinition.GenerationFeatures.KNOWN.contains(feature)) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.GENERATION_FEATURE_UNKNOWN_DISABLED, List.of(feature));
            }
        }
    }

    /** A connection's {@code relationalMapper} post-processors: none names one mapper twice, by the path as written,
     *  and each names a relational mapper (legend-engine's RelationalCompilerExtension and
     *  HelperRelationalDatabaseConnectionBuilder at the pin, after the connection's generation features; its own
     *  words but for a path that names another kind of element, which it crashes on). */
    private static void checkRelationalMapperRefs(com.legend.model.ConnectionDefinition cd, ModelBuilder model) {
        for (List<com.legend.model.RelationalMapperDefinition.Ref> mappers : cd.relationalMappers()) {
            List<String> twice = namedTwice(mappers.stream()
                    .map(com.legend.model.RelationalMapperDefinition.Ref::written).toList());
            if (!twice.isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.CONNECTION_RELATIONAL_MAPPER_DUPLICATES,
                        List.of(String.join(", ", twice)));
            }
            for (com.legend.model.RelationalMapperDefinition.Ref mapper : mappers) {
                if (!model.isRelationalMapper(mapper.path())) {
                    throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                            com.legend.error.CompileKind.MISSING, List.of(model.hasElement(mapper.path())
                                    ? "relational mapper" : "the packageable element", mapper.path()));
                }
            }
        }
    }

    /** A relational mapper, in legend-engine's order (RelationalCompilerExtension's third pass at the pin): no schema
     *  mapped twice among its database mappers, none among its schema mappers, no table among its table mappers (by
     *  the database as written); then each database mapper's and each schema mapper's schema is one its database
     *  declares itself, and each table mapper's table is a table (no view) of a schema of that name in its database
     *  or one it includes. */
    private static void checkRelationalMapper(com.legend.model.RelationalMapperDefinition rm, ModelBuilder model) {
        for (List<String> keys : List.of(
                rm.databaseMappers().stream().flatMap(List::stream)
                        .map(com.legend.model.RelationalMapperDefinition.SchemaPointer::key).toList(),
                rm.schemaMappers().stream()
                        .map(com.legend.model.RelationalMapperDefinition.SchemaPointer::key).toList(),
                rm.tableMappers().stream()
                        .map(com.legend.model.RelationalMapperDefinition.TablePointer::key).toList())) {
            List<String> twice = namedTwice(keys);
            if (!twice.isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.RELATIONAL_MAPPER_DUPLICATES, List.of(String.join(", ", twice)));
            }
        }
        List<com.legend.model.RelationalMapperDefinition.SchemaPointer> schemas = new java.util.ArrayList<>();
        rm.databaseMappers().forEach(schemas::addAll);
        schemas.addAll(rm.schemaMappers());
        for (com.legend.model.RelationalMapperDefinition.SchemaPointer p : schemas) {
            com.legend.model.DatabaseDefinition db = mapperDatabase(p.database(), model);
            if (!db.declaresSchema(p.schema())) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.RELATIONAL_MAPPER_SCHEMA_MISSING,
                        List.of(p.schema(), com.legend.protocol.Protocol.splitFqn(db.qualifiedName())[1]));
            }
        }
        for (com.legend.model.RelationalMapperDefinition.TablePointer p : rm.tableMappers()) {
            com.legend.model.DatabaseDefinition db = mapperDatabase(p.database(), model);
            boolean schemaFound = "default".equals(p.schema());
            boolean tableFound = false;
            for (com.legend.model.DatabaseDefinition each : includeClosure(db, model)) {
                if (each.declaresSchema(p.schema())) {
                    schemaFound = true;
                    tableFound |= schemaTables(each, p.schema()).stream().anyMatch(t -> t.name().equals(p.table()));
                }
            }
            if (!schemaFound) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.RELATIONAL_MAPPER_SCHEMA_MISSING,
                        List.of(p.schema(), com.legend.protocol.Protocol.splitFqn(db.qualifiedName())[1]));
            }
            if (!tableFound) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.RELATIONAL_MAPPER_TABLE_MISSING, List.of(p.table(), p.schema()));
            }
        }
    }

    /** The keys {@code keys} holds more than once, each once, in the order first written. */
    private static List<String> namedTwice(List<String> keys) {
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (String key : keys) {
            counts.merge(key, 1, Integer::sum);
        }
        return counts.entrySet().stream().filter(e -> e.getValue() > 1).map(java.util.Map.Entry::getKey).toList();
    }

    /** The database a relational mapper's pointer names, or legend-engine's refusal ("Can't find database"). */
    private static com.legend.model.DatabaseDefinition mapperDatabase(String path, ModelBuilder model) {
        return model.findDatabase(path).orElseThrow(() -> new com.legend.error.ModelException(
                com.legend.error.LegendCompileException.Phase.MODEL, com.legend.error.CompileKind.MISSING,
                List.of("database", path)));
    }

    /** The tables (no view, no tabular function) {@code db}'s schemas named {@code schema} declare. */
    private static List<com.legend.model.DatabaseDefinition.TableDefinition> schemaTables(
            com.legend.model.DatabaseDefinition db, String schema) {
        List<com.legend.model.DatabaseDefinition.TableDefinition> out = new java.util.ArrayList<>();
        if ("default".equals(schema)) {
            out.addAll(db.defaultSchemaTables());
        }
        for (com.legend.model.DatabaseDefinition.SchemaDefinition s : db.schemas()) {
            if (s.name().equals(schema)) {
                out.addAll(s.tables());
            }
        }
        return out;
    }

    /** {@code db} and every database it includes, each once, {@code db} first. */
    private static List<com.legend.model.DatabaseDefinition> includeClosure(com.legend.model.DatabaseDefinition db,
            ModelBuilder model) {
        List<com.legend.model.DatabaseDefinition> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<com.legend.model.DatabaseDefinition> todo = new java.util.ArrayDeque<>(List.of(db));
        while (!todo.isEmpty()) {
            com.legend.model.DatabaseDefinition next = todo.removeFirst();
            if (!seen.add(next.qualifiedName())) {
                continue;
            }
            out.add(next);
            for (String include : next.includes()) {
                model.findDatabase(include).ifPresent(todo::addLast);
            }
        }
        return out;
    }

    /**
     * A service, by legend-engine's rules in its order (ServiceCompilerExtensionImpl and HelperServiceBuilder at the
     * pin; legend-pure has no service, so the rules hold on every edition): its owners, its annotations, its
     * execution's mapping and runtime, its legacy test, its test suites and its post validations. What types a value
     * (a test's parameter value against the query's parameter, a post validation's parameter against the query's
     * result, a legacy test's assertion) is the type-checker's, in its compile check ({@code ServiceChecks}).
     */
    private static void checkService(com.legend.model.ServiceDefinition sv, ModelBuilder model) {
        com.legend.model.ServiceDefinition.Checked checked = sv.checked();
        if (!sv.owners().isEmpty() && checked.ownership()) {
            throw modelError(com.legend.error.CompileKind.SERVICE_OWNERSHIP_AND_OWNERS);
        }
        requireAnnotations(checked.stereotypes(), checked.taggedValues(), model);
        // the execution: a single one's mapping and runtime where it writes both; a multi one's keyed executions
        com.legend.model.ServiceDefinition.MultiExecution multi = sv.multiExecution();
        if (multi == null) {
            if (sv.mappingRef() != null && (sv.runtimeRef() != null || checked.embeddedRuntime() != null)) {
                requireMapping(sv.mappingRef(), model);
                requireRuntime(sv.runtimeRef(), model);
                if (checked.embeddedRuntime() != null) {
                    checkRuntimeInPlace(checked.embeddedRuntime(), model);
                }
            }
        } else {
            if (multi.executions() == null ? !callsFrom(sv.functionBody()) : multi.executions().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.SERVICE_MULTI_EXECUTION_EMPTY);
            }
            java.util.Set<String> keys = new java.util.HashSet<>();
            for (com.legend.model.ServiceDefinition.KeyedExecution kx
                    : multi.executions() == null ? List.<com.legend.model.ServiceDefinition.KeyedExecution>of()
                            : multi.executions()) {
                requireMapping(kx.mapping(), model);
                requireRuntime(kx.runtime(), model);
                if (kx.embeddedRuntime() != null) {
                    checkRuntimeInPlace(kx.embeddedRuntime(), model);
                }
                if (!keys.add(kx.keyValue())) {
                    throw modelError(com.legend.error.CompileKind.SERVICE_EXECUTION_KEY_TWICE, kx.keyValue());
                }
            }
        }
        if (sv.test() != null) {
            checkLegacyTest(sv.test(), multi);
        }
        List<com.legend.protocol.spec.Variable> parameters = sv.functionBody()
                instanceof com.legend.protocol.spec.LambdaFunction lf ? lf.parameters() : List.of();
        if (sv.testSuites() != null) {
            List<String> twice = writtenTwice(sv.testSuites().stream()
                    .map(com.legend.protocol.Protocol.PServiceTestSuite::id).toList());
            if (!twice.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.TEST_SUITE_IDS_TWICE, String.join(",", twice));
            }
            for (com.legend.protocol.Protocol.PServiceTestSuite suite : sv.testSuites()) {
                checkTestSuite(suite, multi == null, parameters);
            }
        }
        List<com.legend.protocol.Protocol.PPostValidation> validations = checked.postValidations();
        if (!validations.isEmpty()) {
            List<String> twice = writtenTwice(validations.stream().flatMap(v -> v.assertions().stream())
                    .map(com.legend.protocol.Protocol.PPostValidationAssertion::id).toList());
            if (!twice.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.SERVICE_POST_VALIDATION_IDS_TWICE,
                        String.join(",", twice));
            }
            // a multi execution's validations take its key besides the query's parameters
            int expected = parameters.size() + (multi == null ? 0 : 1);
            for (com.legend.protocol.Protocol.PPostValidation v : validations) {
                if (v.parameters().size() != expected) {
                    throw modelError(com.legend.error.CompileKind.SERVICE_POST_VALIDATION_PARAMETER_COUNT,
                            String.valueOf(v.parameters().size()), String.valueOf(expected));
                }
            }
            for (com.legend.protocol.Protocol.PPostValidation v : validations) {
                for (com.legend.protocol.Protocol.PPostValidationAssertion a : v.assertions()) {
                    if (!(a.assertion() instanceof com.legend.protocol.spec.LambdaFunction lf)
                            || lf.parameters().size() != 1) {
                        throw modelError(com.legend.error.CompileKind.SERVICE_POST_VALIDATION_ONE_PARAMETER);
                    }
                }
            }
        }
    }

    /** Each relation-function set's {@code ~func}: a function of the model, of no parameter, returning a Relation
     *  (legend-engine's ClassMappingFirstPassBuilder and MappingValidator at the pin, its words). Its primary key's
     *  columns are the type-checker's ({@code RelationFunctionChecks}). */
    private static void checkRelationFunctionSets(com.legend.model.LegacyMappingDefinition md, ModelBuilder model) {
        for (com.legend.model.ClassMapping cm : md.classMappings()) {
            if (!(cm instanceof com.legend.model.ClassMapping.RelationFunction rf) || rf.funcRef() == null) {
                continue;
            }
            List<com.legend.model.Function> found = model.findFunction(rf.funcRef());
            if (found.isEmpty()) {
                found = model.findFunctionById(rf.funcRef());
            }
            if (found.isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("the packageable element", rf.funcRef()));
            }
            if (found.size() != 1 || !(found.get(0) instanceof com.legend.model.FunctionDefinition fn)) {
                continue;
            }
            if (!fn.parameters().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.RELATION_FUNCTION_ARGUMENTS);
            }
            String returned = typeHead(fn.returnType());
            if (returned != null && !returned.equals(com.legend.compiler.element.type.PlatformTypes.RELATION)) {
                throw modelError(com.legend.error.CompileKind.RELATION_FUNCTION_RETURNS,
                        com.legend.protocol.Protocol.splitFqn(returned)[1]);
            }
        }
    }

    /** A mapping's tests (MappingCompilerExtension's third pass at the pin): each legacy test's object input data
     *  names a class; the suites' ids are each written once; each suite has a test, its tests' ids are each written
     *  once, and each test has one assertion. Their queries are the type-checker's ({@code MappingTestChecks}). */
    private static void checkMappingTests(com.legend.model.LegacyMappingDefinition.MappingTests tests,
            ModelBuilder model) {
        for (com.legend.protocol.Protocol.PLegacyMappingTest legacy : tests.legacy()) {
            for (com.legend.protocol.Protocol.PLegacyInputData data : legacy.inputData()) {
                if (!data.relational() && model.findClass(data.targetPath()).isEmpty()) {
                    throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                            com.legend.error.CompileKind.MISSING, List.of("class", data.targetPath()));
                }
                if (data.relational()) {
                    // a relational input's database (legend-engine's RelationalCompilerExtension, resolveStore)
                    requireStore(data.targetPath(), model);
                }
            }
        }
        List<String> twice = writtenTwice(tests.suites().stream()
                .map(com.legend.protocol.Protocol.PMappingTestSuite::id).toList());
        if (!twice.isEmpty()) {
            throw modelError(com.legend.error.CompileKind.TEST_SUITE_IDS_TWICE, String.join(",", twice));
        }
        for (com.legend.protocol.Protocol.PMappingTestSuite suite : tests.suites()) {
            if (suite.tests().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.TEST_SUITE_EMPTY);
            }
            List<String> ids = writtenTwice(suite.tests().stream()
                    .map(com.legend.protocol.Protocol.PMappingTest::id).toList());
            if (!ids.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.TEST_IDS_TWICE, String.join(",", ids));
            }
            for (com.legend.protocol.Protocol.PMappingTest test : suite.tests()) {
                if (test.assertions().size() != 1) {
                    throw modelError(com.legend.error.CompileKind.MAPPING_TEST_ONE_ASSERTION);
                }
            }
        }
    }

    /** A legacy {@code test:} block against the execution it tests (HelperServiceBuilder.processServiceTest). */
    private static void checkLegacyTest(com.legend.protocol.Protocol.PLegacyServiceTest test,
            com.legend.model.ServiceDefinition.@com.legend.base.Nullable MultiExecution multi) {
        if ("Single".equals(test.kind()) != (multi == null)) {
            throw modelError(com.legend.error.CompileKind.SERVICE_TEST_EXECUTION_MISMATCH);
        }
        if (multi == null) {
            return;
        }
        if (test.keyedTests().isEmpty()) {
            throw modelError(com.legend.error.CompileKind.SERVICE_MULTI_TEST_EMPTY);
        }
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (com.legend.protocol.Protocol.PLegacyServiceTest.PKeyedLegacyTest keyed : test.keyedTests()) {
            if (!keys.add(keyed.key())) {
                throw modelError(com.legend.error.CompileKind.SERVICE_TEST_KEY_TWICE, keyed.key());
            }
        }
        java.util.Set<String> executions = new java.util.HashSet<>();
        if (multi.executions() != null) {
            multi.executions().forEach(kx -> executions.add(kx.keyValue()));
        }
        List<String> without = keys.stream().filter(k -> !executions.contains(k)).toList();
        if (!without.isEmpty()) {
            throw modelError(com.legend.error.CompileKind.SERVICE_TEST_KEYS_WITHOUT_EXECUTION,
                    String.join("', '", without));
        }
    }

    /** A test suite (the service's TestFirstPassBuilder, then each test against the execution): at least one test,
     *  no id twice; each test's assertions, at least one and no id twice; the suite's data; then a single
     *  execution's tests name no key and give each parameter the query requires a value. */
    private static void checkTestSuite(com.legend.protocol.Protocol.PServiceTestSuite suite, boolean single,
            List<com.legend.protocol.spec.Variable> parameters) {
        if (suite.tests().isEmpty()) {
            throw modelError(com.legend.error.CompileKind.SERVICE_TEST_SUITE_EMPTY);
        }
        List<String> twice = writtenTwice(suite.tests().stream()
                .map(com.legend.protocol.Protocol.PServiceTestSuite.PSuiteTest::id).toList());
        if (!twice.isEmpty()) {
            throw modelError(com.legend.error.CompileKind.TEST_IDS_TWICE, String.join(",", twice));
        }
        for (com.legend.protocol.Protocol.PServiceTestSuite.PSuiteTest test : suite.tests()) {
            if (test.assertions().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.SERVICE_TEST_NO_ASSERT);
            }
            List<String> asserts = writtenTwice(test.assertions().stream()
                    .map(com.legend.protocol.Protocol.PTestAssertion::id).toList());
            if (!asserts.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.ASSERTION_IDS_TWICE, String.join(",", asserts));
            }
        }
        com.legend.protocol.Protocol.PServiceTestSuite.PSuiteData data = suite.testData();
        if (data != null && !data.connectionsTestData().isEmpty() && data.serviceTestData() != null
                && !data.serviceTestData().isEmpty()) {
            throw modelError(com.legend.error.CompileKind.SERVICE_TEST_DATA_BOTH);
        }
        for (com.legend.protocol.Protocol.PServiceTestSuite.PSuiteTest test : suite.tests()) {
            if (single && !test.keys().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.SERVICE_TEST_KEYS_ON_SINGLE);
            }
            for (com.legend.protocol.spec.Variable parameter : parameters) {
                boolean given = test.parameters() != null
                        && test.parameters().stream().anyMatch(v -> v.name().equals(parameter.name()));
                if (!given && parameter.multiplicity() instanceof com.legend.protocol.Multiplicity.Concrete m
                        && m.lowerBound() != 0) {
                    throw modelError(com.legend.error.CompileKind.PARAMETER_VALUE_REQUIRED, parameter.name());
                }
            }
        }
    }

    /** Whether {@code query} calls {@code from} with two arguments (meta::pure::mapping::from(T[m],
     *  SingleExecutionParameters[1]), legend-engine's isFromFunctionPresent: where a multi execution writes no
     *  executions, the key is the execution environment's that call reads). */
    private static boolean callsFrom(com.legend.protocol.spec.ValueSpecification query) {
        if (query instanceof com.legend.protocol.spec.AppliedFunction af && af.parameters().size() == 2
                && (af.function().equals("from") || af.function().equals("meta::pure::mapping::from"))) {
            return true;
        }
        for (com.legend.protocol.spec.ValueSpecification child : query.children()) {
            if (callsFrom(child)) {
                return true;
            }
        }
        return false;
    }

    /** A persistence as legend-engine's HelperPersistenceBuilder builds it: its service; a batch persister's model
     *  classes (a flat target shape's class, or each part's property's class), its sink, its ingest mode's fields in
     *  every model class, its target shape's fields; its tests' ids. */
    private static void checkPersistence(com.legend.model.PersistenceDefinition pe, ModelBuilder model) {
        com.legend.protocol.Protocol.PPersistence p = pe.protocol();
        if (p == null) {
            return;
        }
        if (p.service() != null) {
            if (!model.hasElement(p.service())) {
                throw modelError(com.legend.error.CompileKind.MISSING, "the packageable element", p.service());
            }
            if (model.findService(p.service()).isEmpty()) {
                throw modelError(com.legend.error.CompileKind.PERSISTENCE_SERVICE_UNDEFINED, p.service());
            }
        }
        com.legend.protocol.Protocol.PPersistenceNode persister = p.persister();
        if (persister != null) {
            checkPersister(persister, model);
        }
        if (p.tests() != null) {
            List<String> ids = new java.util.ArrayList<>();
            p.tests().forEach(t -> ids.add(t.id()));
            List<String> twice = writtenTwice(ids);
            if (!twice.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.PERSISTENCE_TEST_IDS_TWICE, String.join(",", twice));
            }
            for (com.legend.protocol.Protocol.PPersistenceTest test : p.tests()) {
                if (test.testBatches() != null) {
                    List<String> batches = new java.util.ArrayList<>();
                    test.testBatches().forEach(b -> batches.add(b.id()));
                    List<String> batchesTwice = writtenTwice(batches);
                    if (!batchesTwice.isEmpty()) {
                        throw modelError(com.legend.error.CompileKind.PERSISTENCE_TEST_BATCH_IDS_TWICE,
                                String.join(",", batchesTwice));
                    }
                }
            }
        }
    }

    /** A persister (legend-engine's PersisterBuilder): a batch persister's model classes first, then its sink, its
     *  ingest mode and its target shape; a streaming persister's sink. */
    private static void checkPersister(com.legend.protocol.Protocol.PPersistenceNode persister, ModelBuilder model) {
        if (!"Batch".equals(persister.kind())) {
            checkSink(child(persister, "sink"), model);
            return;
        }
        com.legend.protocol.Protocol.PPersistenceNode shape = child(persister, "targetShape");
        String shapeClassName = shape == null ? null : word(shape, "modelClass");
        // the model classes, by the part's property where the shape has parts (ModelClassByPropertyExtractor)
        java.util.Map<String, ClassDefinition> byProperty = new java.util.LinkedHashMap<>();
        List<ClassDefinition> modelClasses = new java.util.ArrayList<>();
        if (shape != null && shapeClassName != null) {
            ClassDefinition shapeClass = model.findClass(shapeClassName).orElseThrow(
                    () -> modelError(com.legend.error.CompileKind.MISSING, "class", shapeClassName));
            if ("MultiFlat".equals(shape.kind())) {
                for (com.legend.protocol.Protocol.PPersistenceNode part : nodes(shape, "parts")) {
                    String property = word(part, "modelProperty");
                    if (property == null) {
                        continue;
                    }
                    com.legend.protocol.TypeExpression type = ownedPropertyType(shapeClass, property, model);
                    if (type == null) {
                        throw modelError(com.legend.error.CompileKind.MISSING_OWNED_PROPERTY, property,
                                shapeClassName);
                    }
                    String head = typeHead(type);
                    ClassDefinition partClass = head == null ? null : model.findClass(head).orElse(null);
                    if (partClass == null) {
                        throw modelError(com.legend.error.CompileKind.PERSISTENCE_MODEL_PROPERTY_NOT_CLASS, property);
                    }
                    byProperty.put(property, partClass);
                }
                modelClasses.addAll(byProperty.values());
            } else {
                modelClasses.add(shapeClass);
            }
        }
        checkSink(child(persister, "sink"), model);
        // the ingest mode's fields, each a property every model class declares itself
        com.legend.protocol.Protocol.PPersistenceNode ingest = child(persister, "ingestMode");
        if (ingest != null) {
            List<String> fields = new java.util.ArrayList<>();
            com.legend.protocol.Protocol.PPersistenceNode merge = child(ingest, "mergeStrategy");
            addWord(fields, merge, "deleteField");
            com.legend.protocol.Protocol.PPersistenceNode transaction = child(ingest, "transactionMilestoning");
            com.legend.protocol.Protocol.PPersistenceNode transactionDerivation =
                    transaction == null ? null : child(transaction, "derivation");
            addWord(fields, transactionDerivation, "sourceDateTimeInField");
            addWord(fields, transactionDerivation, "sourceDateTimeOutField");
            com.legend.protocol.Protocol.PPersistenceNode validity = child(ingest, "validityMilestoning");
            com.legend.protocol.Protocol.PPersistenceNode validityDerivation =
                    validity == null ? null : child(validity, "derivation");
            addWord(fields, validityDerivation, "sourceDateTimeFromField");
            addWord(fields, validityDerivation, "sourceDateTimeThruField");
            for (String field : fields) {
                for (ClassDefinition modelClass : modelClasses) {
                    requireOwnProperty(modelClass, field);
                }
            }
        }
        // the target shape's fields (TargetShapeBuilder)
        if (shape != null && shapeClassName != null) {
            ClassDefinition shapeClass = model.findClass(shapeClassName).orElseThrow();
            if ("MultiFlat".equals(shape.kind())) {
                for (com.legend.protocol.Protocol.PPersistenceNode part : nodes(shape, "parts")) {
                    String property = word(part, "modelProperty");
                    if (property == null) {
                        continue;
                    }
                    requireOwnProperty(shapeClass, property);
                    ClassDefinition partClass = byProperty.get(property);
                    if (partClass != null) {
                        checkShapeFields(part, partClass);
                    }
                }
            } else {
                checkShapeFields(shape, shapeClass);
            }
        }
    }

    /** A flat shape's or a part's partition fields and its deduplication's version field, each a property
     *  {@code modelClass} declares itself. */
    private static void checkShapeFields(com.legend.protocol.Protocol.PPersistenceNode shape,
            ClassDefinition modelClass) {
        for (com.legend.protocol.Protocol.PPersistenceEntry e : shape.entries()) {
            if (e instanceof com.legend.protocol.Protocol.PPersistenceEntry.Strings strings
                    && strings.key().equals("partitionFields")) {
                for (String field : strings.values()) {
                    requireOwnProperty(modelClass, field);
                }
            }
        }
        List<String> version = new java.util.ArrayList<>();
        addWord(version, child(shape, "deduplicationStrategy"), "versionField");
        for (String field : version) {
            requireOwnProperty(modelClass, field);
        }
    }

    /** A sink's element: a relational sink's database, an object storage sink's binding. */
    private static void checkSink(com.legend.protocol.Protocol.@com.legend.base.Nullable PPersistenceNode sink,
            ModelBuilder model) {
        if (sink == null) {
            return;
        }
        for (com.legend.protocol.Protocol.PPersistenceEntry e : sink.entries()) {
            if (e instanceof com.legend.protocol.Protocol.PPersistenceEntry.Pointer pointer) {
                if (!model.hasElement(pointer.path())) {
                    throw modelError(com.legend.error.CompileKind.MISSING, "the packageable element", pointer.path());
                }
                if (pointer.key().equals("database") && model.findDatabase(pointer.path()).isEmpty()) {
                    throw modelError(com.legend.error.CompileKind.PERSISTENCE_DATABASE_UNDEFINED, pointer.path());
                }
                if (pointer.key().equals("binding") && !model.isBinding(pointer.path())) {
                    throw modelError(com.legend.error.CompileKind.PERSISTENCE_BINDING_UNDEFINED, pointer.path());
                }
            }
        }
    }

    /** A persistence context as legend-engine's HelperPersistenceContextBuilder builds it: its persistence, its
     *  service parameters' connections, its sink connection. */
    private static void checkPersistenceContext(com.legend.model.PersistenceContextDefinition pc, ModelBuilder model) {
        com.legend.protocol.Protocol.PPersistenceContext p = pc.protocol();
        if (p == null) {
            return;
        }
        if (!model.hasElement(p.persistence())) {
            throw modelError(com.legend.error.CompileKind.MISSING, "the packageable element", p.persistence());
        }
        if (!model.isPersistence(p.persistence())) {
            throw modelError(com.legend.error.CompileKind.PERSISTENCE_CONTEXT_PERSISTENCE_UNDEFINED, p.persistence());
        }
        for (com.legend.protocol.Protocol.PCtxParam parameter : p.serviceParameters()) {
            if (parameter.value() instanceof com.legend.protocol.Protocol.PCtxParamValue.ConnectionPtr ptr) {
                requireConnection(ptr.path(), model);
            } else if (parameter.value() instanceof com.legend.protocol.Protocol.PCtxParamValue.ConnectionVal val
                    && val.connection() instanceof com.legend.protocol.Protocol.PConnectionPointer pointer) {
                requireConnection(pointer.connection(), model);
            }
        }
        if (p.sinkConnection() instanceof com.legend.protocol.Protocol.PConnectionPointer pointer) {
            requireConnection(pointer.connection(), model);
        }
    }

    /** A store's test data that is relation data, written in place or a data element's: each relation element is a
     *  schema and a table (legend-engine's RelationalCompilerExtension, its store-to-data processor). */
    private static void checkStoreRelationElements(com.legend.protocol.Protocol.PTestData data, ModelBuilder model) {
        if (model.findDatabase(data.storePath()).isEmpty()) {
            return;
        }
        List<List<String>> paths = new java.util.ArrayList<>();
        if (data.data() instanceof com.legend.protocol.Protocol.PRelationData re) {
            re.relationElements().forEach(e -> paths.add(e.paths()));
        } else if (data.data() instanceof com.legend.protocol.Protocol.PDataReference ref) {
            model.findData(ref.dataElement().path()).ifPresent(dd -> {
                if (dd.body().value() instanceof com.legend.protocol.Protocol.PRelationData rd) {
                    rd.relationElements().forEach(e -> paths.add(e.paths()));
                }
            });
        }
        for (List<String> path : paths) {
            if (path.size() != 2) {
                throw modelError(com.legend.error.CompileKind.RELATION_ELEMENT_NOT_SCHEMA_TABLE);
            }
        }
    }

    /** A data element (legend-engine's DataElementCompilerExtension): not both embedded data and resolvers; its data
     *  compiled, and no reference to a data element. */
    private static void checkData(com.legend.model.DataDefinition dd, ModelBuilder model) {
        com.legend.protocol.Protocol.PDataBody body = dd.body();
        if (body.value() != null && !body.resolvers().isEmpty()) {
            throw modelError(com.legend.error.CompileKind.DATA_BOTH);
        }
        if (body.value() != null) {
            checkEmbeddedData(body.value(), model);
            if (body.value() instanceof com.legend.protocol.Protocol.PDataReference) {
                throw modelError(com.legend.error.CompileKind.DATA_REFERENCE_IN_DATA);
            }
        }
    }

    /** Embedded data as legend-engine's EmbeddedDataCompilerHelper compiles it: relation data's paths each once, a
     *  relational CSV's tables each once, a model store's data present and each of its classes found (its embedded
     *  data compiled too), a reference's element a data element. */
    private static void checkEmbeddedData(com.legend.protocol.Protocol.PEmbeddedDataValue value, ModelBuilder model) {
        switch (value) {
            case com.legend.protocol.Protocol.PRelationData rd -> {
                java.util.Set<String> paths = new java.util.HashSet<>();
                for (com.legend.protocol.Protocol.PRelationElement element : rd.relationElements()) {
                    String path = String.join(".", element.paths());
                    if (!paths.add(path)) {
                        throw modelError(com.legend.error.CompileKind.DATA_RELATION_PATH_TWICE, path);
                    }
                }
            }
            case com.legend.protocol.Protocol.PRelationalCsvData csv -> {
                java.util.Set<String> tables = new java.util.HashSet<>();
                for (com.legend.protocol.Protocol.PRelationalCsvTable table : csv.tables()) {
                    String path = table.schema() + "." + table.table();
                    if (!tables.add(path)) {
                        throw modelError(com.legend.error.CompileKind.DATA_CSV_TABLE_TWICE, path);
                    }
                }
            }
            case com.legend.protocol.Protocol.PModelStoreData ms -> {
                if (ms.modelData().isEmpty()) {
                    throw modelError(com.legend.error.CompileKind.DATA_MODEL_STORE_EMPTY);
                }
                for (com.legend.protocol.Protocol.PModelData data : ms.modelData()) {
                    if (model.findClass(data.model()).isEmpty()) {
                        throw modelError(com.legend.error.CompileKind.MISSING, "class", data.model());
                    }
                    if (data instanceof com.legend.protocol.Protocol.PModelEmbeddedData embedded) {
                        checkEmbeddedData(embedded.data(), model);
                    }
                }
            }
            case com.legend.protocol.Protocol.PDataReference ref -> {
                String path = ref.dataElement().path();
                if (!model.hasElement(path)) {
                    throw modelError(com.legend.error.CompileKind.MISSING, "the packageable element", path);
                }
                if (model.findData(path).isEmpty()) {
                    throw modelError(com.legend.error.CompileKind.DATA_REFERENCE_NOT_DATA);
                }
            }
            default -> {
            }
        }
    }

    /** {@code path}, a connection the model declares (legend-engine's CompileContext.resolveConnection). */
    private static void requireConnection(String path, ModelBuilder model) {
        if (model.findConnection(path).isEmpty() && !model.isModelConnection(path)) {
            throw modelError(com.legend.error.CompileKind.MISSING, "connection", path);
        }
    }

    /** {@code field}, a property {@code modelClass} declares itself (legend-engine's validateAndResolveProperty). */
    private static void requireOwnProperty(ClassDefinition modelClass, String field) {
        for (ClassDefinition.PropertyDefinition property : modelClass.properties()) {
            if (property.name().equals(field)) {
                return;
            }
        }
        throw modelError(com.legend.error.CompileKind.PERSISTENCE_PROPERTY_MISSING, field, modelClass.qualifiedName());
    }

    /** The type of {@code name}, a property {@code owner} declares itself or an association declares on it (legend-
     *  engine's HelperModelBuilder.getOwnedProperty), or null. */
    private static com.legend.protocol.@com.legend.base.Nullable TypeExpression ownedPropertyType(ClassDefinition owner, String name,
            ModelBuilder model) {
        for (ClassDefinition.PropertyDefinition property : owner.properties()) {
            if (property.name().equals(name)) {
                return property.type();
            }
        }
        return model.findAssociationProperty(owner.qualifiedName(), name).orElse(null);
    }

    /** The name a type is headed by, or null (a function type, a relation type). */
    private static @com.legend.base.Nullable String typeHead(com.legend.protocol.TypeExpression type) {
        return switch (type) {
            case com.legend.protocol.TypeExpression.NameRef nr -> nr.name();
            case com.legend.protocol.TypeExpression.Generic g -> g.name();
            default -> null;
        };
    }

    /** The node {@code node} writes at {@code key}, or null. */
    private static com.legend.protocol.Protocol.@com.legend.base.Nullable PPersistenceNode child(
            com.legend.protocol.Protocol.@com.legend.base.Nullable PPersistenceNode node, String key) {
        if (node == null) {
            return null;
        }
        for (com.legend.protocol.Protocol.PPersistenceEntry e : node.entries()) {
            if (e instanceof com.legend.protocol.Protocol.PPersistenceEntry.Node n && n.key().equals(key)) {
                return n.node();
            }
        }
        return null;
    }

    /** The nodes {@code node} lists at {@code key} (a multi-flat shape's parts). */
    private static List<com.legend.protocol.Protocol.PPersistenceNode> nodes(
            com.legend.protocol.Protocol.PPersistenceNode node, String key) {
        for (com.legend.protocol.Protocol.PPersistenceEntry e : node.entries()) {
            if (e instanceof com.legend.protocol.Protocol.PPersistenceEntry.NodeList l && l.key().equals(key)) {
                return l.nodes();
            }
        }
        return List.of();
    }

    /** The word {@code node} writes at {@code key}: a scalar's value, or a bare keyword the grammar reads as a leaf
     *  node (a name written in CamelCase), or null. */
    private static @com.legend.base.Nullable String word(com.legend.protocol.Protocol.PPersistenceNode node,
            String key) {
        for (com.legend.protocol.Protocol.PPersistenceEntry e : node.entries()) {
            if (!e.key().equals(key)) {
                continue;
            }
            return switch (e) {
                case com.legend.protocol.Protocol.PPersistenceEntry.Scalar scalar -> scalar.value();
                case com.legend.protocol.Protocol.PPersistenceEntry.Node n when n.node().entries().isEmpty() ->
                        n.node().kind();
                default -> null;
            };
        }
        return null;
    }

    /** Add the word {@code node} writes at {@code key} to {@code into}, where it writes one. */
    private static void addWord(List<String> into,
            com.legend.protocol.Protocol.@com.legend.base.Nullable PPersistenceNode node, String key) {
        if (node != null) {
            String w = word(node, key);
            if (w != null) {
                into.add(w);
            }
        }
    }

    /** The ids {@code ids} holds more than once, each once, in the order first written. */
    private static List<String> writtenTwice(List<String> ids) {
        return namedTwice(ids);
    }

    /** A model error of {@code kind}, its operands {@code operands}. */
    private static com.legend.error.ModelException modelError(com.legend.error.CompileKind kind, String... operands) {
        return new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, kind,
                List.of(operands));
    }

    /** A runtime written in place (a service's execution, a keyed execution's), which no index holds: its mappings,
     *  its stores and connections (an inline one its own), and each inline connection's names (legend-engine's
     *  HelperRuntimeBuilder.buildEngineRuntime). */
    private static void checkRuntimeInPlace(com.legend.model.RuntimeDefinition rt, ModelBuilder model) {
        for (String mapping : rt.mappings()) {
            requireMapping(mapping, model);
        }
        java.util.Set<String> inline = new java.util.HashSet<>();
        rt.inlineConnections().forEach(c -> inline.add(c.qualifiedName()));
        for (java.util.Map.Entry<String, List<String>> binding : rt.connectionBindings().entrySet()) {
            requireStore(binding.getKey(), model);
            for (String connection : binding.getValue()) {
                if (!inline.contains(connection) && model.findConnection(connection).isEmpty()
                        && !model.isModelConnection(connection) && !model.hasElement(connection)) {
                    throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                            com.legend.error.CompileKind.MISSING, List.of("connection", connection));
                }
            }
        }
        checkInlineConnections(rt, model);
    }

    /** A runtime's connections written in place: a model connection's class (Json, Xml), a chain's mappings, a
     *  relational one's generation features and relational mappers. */
    private static void checkInlineConnections(com.legend.model.RuntimeDefinition rt, ModelBuilder model) {
        for (com.legend.model.JsonModelConnection json : rt.jsonConnections()) {
            if (model.findClass(json.className()).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("class", json.className()));
            }
        }
        for (com.legend.model.PackageableElement c : rt.inlineConnections()) {
            switch (c) {
                case com.legend.model.ModelConnectionDefinition mc -> {
                    if (model.findClass(mc.className()).isEmpty()) {
                        throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                                com.legend.error.CompileKind.MISSING, List.of("class", mc.className()));
                    }
                }
                case com.legend.model.ModelChainConnectionDefinition mcc -> {
                    for (String mapping : mcc.mappings()) {
                        requireMapping(mapping, model);
                    }
                }
                case com.legend.model.ConnectionDefinition cd -> {
                    checkGenerationFeatures(cd);
                    checkRelationalMapperRefs(cd, model);
                }
                default -> {
                    // a connection of a kind lite carries by name only (ServiceStore, Deephaven, Elasticsearch)
                }
            }
        }
    }

    /** An execution environment's executions (HelperServiceBuilder.processExecutionParameters at the pin): each one's
     *  mapping; a runtime or runtime components, not both; the runtime, or the components' binding, runtime and
     *  class. */
    private static void checkExecutionEnvironment(com.legend.model.ExecutionEnvironmentDefinition ee,
            ModelBuilder model) {
        for (com.legend.model.ServiceDefinition.KeyedExecution kx : ee.executions()) {
            requireMapping(kx.mapping(), model);
            boolean runtime = kx.runtime() != null || kx.embeddedRuntime() != null;
            if (runtime && kx.components() != null) {
                throw modelError(com.legend.error.CompileKind.EXECUTION_ENVIRONMENT_RUNTIME_AND_COMPONENTS);
            }
            if (runtime) {
                requireRuntime(kx.runtime(), model);
                if (kx.embeddedRuntime() != null) {
                    checkRuntimeInPlace(kx.embeddedRuntime(), model);
                }
                continue;
            }
            com.legend.model.ServiceDefinition.RuntimeComponents c = kx.components();
            if (c == null) {
                continue;
            }
            if (!model.hasElement(c.binding())) {
                throw modelError(com.legend.error.CompileKind.EXECUTION_ENVIRONMENT_BINDING,
                        "'" + c.binding() + "' is not a valid PackageableElement");
            }
            if (!model.isBinding(c.binding())) {
                throw modelError(com.legend.error.CompileKind.EXECUTION_ENVIRONMENT_BINDING, "provide a valid Binding");
            }
            requireRuntime(c.runtime(), model);
            if (model.findClass(c.clazz()).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("class", c.clazz()));
            }
        }
    }

    /**
     * Every stereotype and tag names a profile the model has, and one that profile declares -- legend-engine's
     * PureModel.getProfile / getStereotype / getTag, in its words. The platform's own profiles (legend-pure's, carried
     * by the prelude) are the model's like any other (2026-10-21; before, no annotation was checked, and a bare
     * {@code temporal} stood for the platform's profile unresolved).
     */
    static void requireAnnotations(List<com.legend.model.StereotypeApplication> stereotypes,
            List<com.legend.model.TaggedValue> taggedValues, ModelBuilder model) {
        for (com.legend.model.StereotypeApplication st : stereotypes) {
            if (!profile(st.profileName(), model).stereotypes().contains(st.stereotypeName())) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING_PROFILE_MEMBER, List.of("stereotype", st.stereotypeName(), st.profileName()));
            }
        }
        for (com.legend.model.TaggedValue tv : taggedValues) {
            if (!profile(tv.profileName(), model).tags().contains(tv.tagName())) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING_PROFILE_MEMBER, List.of("tag", tv.tagName(), tv.profileName()));
            }
        }
    }

    /** Annotations carried as their protocol records (a derived property's, an ingest's), checked as any annotation is. */
    /** The property of {@code document} that says the day a delivery of {@code ingest} is of: there, a day, in every one. */
    private static void requireADay(com.legend.model.IngestDefinition ingest, String property, String document,
            ModelBuilder model) {
        ClassDefinition.PropertyDefinition day = null;
        java.util.ArrayDeque<String> classes = new java.util.ArrayDeque<>(List.of(document));
        while (day == null && !classes.isEmpty()) {
            ClassDefinition of = model.findClass(classes.poll()).orElse(null);
            if (of != null) {
                day = of.properties().stream().filter(p -> p.name().equals(property)).findFirst().orElse(null);
                of.superClasses().stream().filter(com.legend.protocol.TypeExpression.NameRef.class::isInstance).forEach(s ->
                        classes.add(((com.legend.protocol.TypeExpression.NameRef) s).name()));
            }
        }
        String why = day == null ? "which is neither a column of a dataset nor a property of " + document
                : !(day.type() instanceof com.legend.protocol.TypeExpression.NameRef t) || !(t.name().equals("StrictDate")
                        || t.name().endsWith("::StrictDate")) ? "a property of " + document + " that is no day (StrictDate)"
                : !day.multiplicity().equals(com.legend.protocol.Multiplicity.range(1, 1)) ? "a property of " + document
                        + " that a delivery may leave out (write it [1])" : null;
        if (why != null) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, "the ingest '"
                    + ingest.qualifiedName() + "' reads its rows' day from '" + property + "', " + why);
        }
    }

    private static void requireWrittenAnnotations(List<com.legend.protocol.Protocol.PStereotype> written,
            List<com.legend.protocol.Protocol.PTaggedValue> tagged, ModelBuilder model) {
        requireAnnotations(written.stream().map(st -> new com.legend.model.StereotypeApplication(st.profile(), st.value()))
                .toList(), tagged.stream().map(tv -> new com.legend.model.TaggedValue(tv.tag().profile(), tv.tag().value(),
                        tv.value())).toList(), model);
    }

    private static com.legend.model.ProfileDefinition profile(String fqn, ModelBuilder model) {
        return model.findProfile(fqn).orElseThrow(() -> new com.legend.error.ModelException(
                com.legend.error.LegendCompileException.Phase.MODEL, com.legend.error.CompileKind.MISSING_PROFILE, List.of(fqn)));
    }

    /** A named mapping exists; {@code null} is a reference not written (an optional one). */
    private static void requireMapping(@com.legend.base.Nullable String mapping, ModelBuilder model) {
        if (mapping != null && !model.hasMapping(mapping)) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.MISSING, List.of("mapping", mapping));
        }
    }

    /** A mapping provider names a data product, and one key that names a model access group of it, whose mapping
     *  exists (docs/DEPLOYMENT_DESIGN_2026_11_14.md §7; {@code null}: none written). */
    private static void requireProvider(com.legend.model.DataSpaceDefinition.@com.legend.base.Nullable MappingProvider p,
            ModelBuilder model) {
        if (p == null) {
            return;
        }
        // the provider's mapping as an include of the data space reads it (one reading of a provider)
        requireMapping(com.legend.compiler.DataSpaceIncludes.providedMapping(p, model::findDataProduct), model);
    }

    /** A named runtime exists ({@code null}: none written, or an inline one). */
    private static void requireRuntime(@com.legend.base.Nullable String runtime, ModelBuilder model) {
        if (runtime != null && model.findRuntime(runtime).isEmpty()) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.MISSING, List.of("runtime", runtime));
        }
    }

    /** A named store exists: the model store, a database, or another store element ({@code null}: none written). */
    private static void requireStore(@com.legend.base.Nullable String store, ModelBuilder model) {
        if (store != null && !"ModelStore".equals(store) && model.findDatabase(store).isEmpty()
                && !model.hasElement(store)) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.MISSING_STORE, List.of(store));
        }
    }

    /** Every FQN registered more than once in {@code model}'s shared element
     * namespace ({@link ModelBuilder#duplicateElements}) is refused with the
     * engine's "Duplicated element" (D6b): thrown in a strict build, walled
     * under the FQN in a tolerant one. Run BEFORE Phase E reads the index
     * (so a duplicate's refusal is ITS reason, never a downstream confusion
     * from whichever definition won the slot: a second mapping's include
     * ordering, a loser's own shape) and again at the gate, where the boot
     * layer's elements join the index. */
    static void refuseDuplicates(ModelBuilder model,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink) {
        model.duplicateElements().forEach(fqn ->
                withElement(fqn, () -> {
                    throw new com.legend.error.ModelException(
                            com.legend.error.LegendCompileException.Phase.MODEL,
                            com.legend.error.CompileKind.DUPLICATE_ELEMENT, List.of(fqn));
                }, wallSink));
    }

    /** Attach the element FQN to escaping ModelExceptions (positions wave). */
    static void withElement(String elementFqn, Runnable work,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink) {
        try {
            work.run();
        } catch (com.legend.error.ModelException e) {
            if (wallSink != null) {
                // POISON-NOT-DROP: record the first reason and keep the
                // element — use-time compilation re-fails loudly
                wallSink.putIfAbsent(e.element() != null ? e.element() : elementFqn,
                        String.valueOf(e.getMessage()).split("\n")[0]);
                return;
            }
            if (e.element() != null) {
                throw e;
            }
            throw com.legend.error.ModelException.attributed(e, elementFqn);
        }
    }

    /** A class's supertypes: each a type that exists, and a class. {@link #checkClass}'s first check, and a hierarchy
     *  walk's that climbs to a supertype the model has no class for ({@link PureModelContext#checkSuperTypes}). */
    static void checkSuperTypes(ClassDefinition cd, TypeClassifier classifier) {
        List<String> typeParams = cd.typeParams();
        for (com.legend.protocol.TypeExpression sup : cd.superClasses()) {
            // a supertype is a type that exists (its head and each argument: classify) and a class, in legend-engine's
            // words (ClassCompilerExtension: "Invalid supertype", the class by its NAME), which legend-pure refuses too
            // (TypeValidator: "Invalid generalization"). A bare supertype's arity is not checked: the engine resolves a
            // supertype by its path alone (CompileContext.resolveGenericType, no count), and its grammar drops a
            // supertype's arguments (2026-10-21, the independent audit: `extends Pair<String, Integer>` read at its
            // dialect was refused)
            classifier.classify(sup, typeParams);
            if (sup instanceof com.legend.protocol.TypeExpression.Generic) {
                // its arguments where written (lite's dialect), counted as legend-pure counts them
                classifier.requireArguments(sup, typeParams);
            }
            String supFqn = TypeClassifier.headFqn(sup);
            // its kind, not its catalog entry: the native catalog lists the primitives among its classes; a type
            // parameter is no class either (it was a crash: no type of that name)
            if (typeParams.contains(supFqn) || !(classifier.findType(supFqn).orElseThrow(() -> new IllegalStateException(
                    supFqn + " classified as a type but has none")) instanceof com.legend.compiler.element.type.Type.ClassType)) {
                throw new com.legend.error.ModelException(
                        com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.INVALID_SUPERTYPE,
                        List.of(com.legend.protocol.Protocol.splitFqn(cd.qualifiedName())[1], supFqn));
            }
        }
    }

    /** Class references: property/derived types + realizer functions + constraint shapes.
     * D6b additions: duplicate stored-property names (engine parity:
     * "Found duplicated property") and EAGER multiplicity-bound
     * validation — the {@code Bounded} constructor guard otherwise fires
     * lazily at first class demand as a raw, unattributed
     * {@code IllegalArgumentException}. (Derived-property NAME dups stay
     * accepted: qualified properties legally overload.) */
    private static void checkClass(ClassDefinition cd, TypeClassifier classifier,
                                   FunctionCompiler functions, ModelBuilder model) {
        List<String> typeParams = cd.typeParams();
        requireAnnotations(cd.stereotypes(), cd.taggedValues(), model);
        for (ClassDefinition.PropertyDefinition pd : cd.properties()) {
            requireAnnotations(pd.stereotypes(), pd.taggedValues(), model);
        }
        checkSuperTypes(cd, classifier);
        java.util.Set<String> propertyNames = new java.util.HashSet<>();
        for (ClassDefinition.PropertyDefinition pd : cd.properties()) {
            if (!propertyNames.add(pd.name())) {
                throw new com.legend.error.ModelException(
                        com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.DUPLICATE_PROPERTY,
                        List.of(com.legend.protocol.Protocol.splitFqn(cd.qualifiedName())[1], pd.name()));
            }
            classifier.classify(pd.type(), typeParams);
            classifier.requireArguments(pd.type(), typeParams);
            requireValidBounds(pd.multiplicity(),
                    () -> "property '" + pd.name() + "' of " + cd.qualifiedName());
            if (pd.hasDefault() && pd.multiplicity() instanceof com.legend.protocol.Multiplicity.Concrete m
                    && m.lowerBound() == 0) {
                // legend-pure's PropertyValidator, a kind whose upstream words are the edge's (J10, 2026-11-17; its
                // default value's TYPE is the body phase's: the lifted <class>$default$<property>,
                // ModelNormalizer.liftDefaults)
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.DEFAULT_ON_OPTIONAL, List.of(pd.name()));
            }
        }
        for (DerivedPropertyDefinition dp : cd.derivedProperties()) {
            requireWrittenAnnotations(dp.stereotypes(), dp.taggedValues(), model);
            classifier.classify(dp.type(), typeParams);
            classifier.requireArguments(dp.type(), typeParams);
            requireValidBounds(dp.multiplicity(),
                    () -> "derived property '" + dp.name() + "' of " + cd.qualifiedName());
            for (ParameterDefinition p : dp.parameters()) {
                classifier.classify(p.type(), typeParams);
                classifier.requireArguments(p.type(), typeParams);
                requireValidBounds(p.multiplicity(),
                        () -> "parameter '" + p.name() + "' of derived property '"
                                + dp.name() + "' of " + cd.qualifiedName());
            }
            functions.requireFunction(
                    realizedFqn(dp.realization(), SynthFqn.prop(cd.qualifiedName(), dp.name())),
                    () -> "derived property '" + dp.name() + "' of " + cd.qualifiedName());
        }
        for (ConstraintDefinition con : cd.constraints()) {
            String fqn = realizedFqn(con.realization(),
                    SynthFqn.constraint(cd.qualifiedName(), con.name()));
            java.util.function.Supplier<String> site =
                    () -> "constraint '" + con.name() + "' of " + cd.qualifiedName();
            functions.requireFunction(fqn, site);
            functions.requireShape(fqn, FunctionCompiler::returnsBooleanOne,
                    site, "returning Boolean[1]");
        }
    }

    /** Two definitions with the SAME dispatch identity
     * ({@link Function#signatureKey()} — name + canonical parameter
     * spellings) can never be told apart at a call site: real pure
     * rejects the second definition; silently letting one win answers
     * calls with an arbitrary body. */
    private static void checkDuplicateSignatures(List<Function> functions, List<com.legend.model.FunctionId> ids,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink,
            java.util.Set<com.legend.model.FunctionId> priorKeys) {
        java.util.Set<com.legend.model.FunctionId> seen = new java.util.HashSet<>();
        for (int i = 0; i < functions.size(); i++) {
            Function f = functions.get(i);
            com.legend.model.FunctionId key = ids.get(i);
            if (priorKeys.contains(key) || !seen.add(key)) {
                com.legend.model.FunctionDefinition.Synthesized lifted =
                        f instanceof com.legend.model.FunctionDefinition fd ? fd.synthesizedFrom() : null;
                if (lifted != null && lifted.hat() == com.legend.model.SynthHat.PROP) {
                    // a class's derived property declared twice with one signature (the id spells its parameters
                    // and its type, as legend-pure's FunctionDescriptor does): legend-pure's ClassValidator, its
                    // class refused, on every edition (S395; the user, 2026-12-20: "Yes fail on duplicate derived
                    // properties everywhere")
                    withElement(lifted.ownerFqn(), () -> {
                        throw new com.legend.error.ModelException(
                                com.legend.error.LegendCompileException.Phase.MODEL,
                                com.legend.error.CompileKind.DUPLICATE_QUALIFIED_PROPERTY,
                                List.of(com.legend.protocol.Protocol.splitFqn(lifted.ownerFqn())[1],
                                        lifted.memberName()));
                    }, wallSink);
                    continue;
                }
                withElement(key.qualified(), () -> {
                    throw new com.legend.error.ModelException(
                            com.legend.error.LegendCompileException.Phase.MODEL,
                            "function '" + f.qualifiedName()
                                    + "' is defined more than once with the same"
                                    + " signature — calls would be ambiguous");
                }, wallSink);
            }
        }
    }

    /** Function signature references (params + return). */
    private static void checkFunction(Function f, TypeClassifier classifier, ModelBuilder model) {
        requireAnnotations(f.stereotypes(), f.taggedValues(), model);
        // a declaration's types name their classes' arguments; lite's own synthesized signatures name a mapped class
        // bare (TypeClassifier.requireArguments)
        boolean declared = !(f instanceof com.legend.model.FunctionDefinition fd && fd.isSynthesized());
        for (var p : f.parameters()) {
            classifier.classify(p.type(), f.typeParameters());
            if (declared) {
                classifier.requireArguments(p.type(), f.typeParameters());
            }
        }
        classifier.classify(f.returnType(), f.typeParameters());
        if (declared) {
            classifier.requireArguments(f.returnType(), f.typeParameters());
        }
        if (f instanceof com.legend.model.FunctionDefinition fd && !fd.testSuites().isEmpty()) {
            checkFunctionTests(fd, model);
        }
    }

    /** A function's test suites (legend-engine's HelperFunctionBuilder, then its FunctionValidator, at the pin): the
     *  suites' ids each written once; each suite has a test, its tests' ids and its test data's stores each written
     *  once; each test's values name a parameter and it has an assertion; then each parameter that requires a value
     *  has one, and each value names a parameter of the function. A value's type is the type-checker's
     *  ({@code FunctionTestChecks}). legend-pure has no function test, so every edition holds them. */
    private static void checkFunctionTests(com.legend.model.FunctionDefinition fd, ModelBuilder model) {
        List<String> twice = writtenTwice(fd.testSuites().stream()
                .map(com.legend.protocol.Protocol.PTestSuite::id).filter(java.util.Objects::nonNull).toList());
        if (!twice.isEmpty()) {
            throw modelError(com.legend.error.CompileKind.TEST_SUITE_IDS_TWICE, String.join(",", twice));
        }
        for (com.legend.protocol.Protocol.PTestSuite suite : fd.testSuites()) {
            if (suite.tests().isEmpty()) {
                throw modelError(com.legend.error.CompileKind.TEST_SUITE_EMPTY);
            }
            List<String> ids = writtenTwice(suite.tests().stream()
                    .map(com.legend.protocol.Protocol.PFunctionTest::id).toList());
            if (!ids.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.TEST_IDS_TWICE, String.join(",", ids));
            }
            List<String> stores = writtenTwice(suite.testData().stream()
                    .map(com.legend.protocol.Protocol.PTestData::storePath).toList());
            if (!stores.isEmpty()) {
                throw modelError(com.legend.error.CompileKind.FUNCTION_TEST_DATA_TWICE, String.join(",", stores));
            }
            for (com.legend.protocol.Protocol.PTestData data : suite.testData()) {
                checkStoreRelationElements(data, model);
            }
            for (com.legend.protocol.Protocol.PFunctionTest test : suite.tests()) {
                for (com.legend.protocol.Protocol.PTestParam value : test.parameters()) {
                    if (value.name() == null || value.name().isEmpty()) {
                        throw modelError(com.legend.error.CompileKind.FUNCTION_TEST_VALUE_UNNAMED);
                    }
                }
                if (test.assertion() == null) {
                    throw modelError(com.legend.error.CompileKind.TEST_NO_ASSERT);
                }
            }
        }
        for (com.legend.protocol.Protocol.PTestSuite suite : fd.testSuites()) {
            for (com.legend.protocol.Protocol.PFunctionTest test : suite.tests()) {
                List<String> unknown = new java.util.ArrayList<>(test.parameters().stream()
                        .map(com.legend.protocol.Protocol.PTestParam::name).distinct().toList());
                for (com.legend.model.FunctionDefinition.ParameterDefinition parameter : fd.parameters()) {
                    boolean given = unknown.remove(parameter.name());
                    if (!given && parameter.multiplicity() instanceof com.legend.protocol.Multiplicity.Concrete m
                            && m.lowerBound() != 0) {
                        throw modelError(com.legend.error.CompileKind.PARAMETER_VALUE_REQUIRED, parameter.name());
                    }
                }
                if (!unknown.isEmpty()) {
                    throw modelError(com.legend.error.CompileKind.FUNCTION_TEST_VALUES_UNKNOWN,
                            String.join(",", unknown));
                }
            }
        }
    }

    /**
     * F.b mapping-binding integrity: every class binding names a real class
     * realized by a real {@code (): Class[*]} function; every association
     * binding names a real association realized by a real
     * {@code (Source, Target): Boolean[1]} predicate.
     */
    private static void checkMapping(MappingDefinition md, ModelBuilder model,
                                     TypeClassifier classifier, FunctionCompiler functions) {
        // an include's store substitutions name stores (legend-engine resolves both sides as stores,
        // MappingIncludedMappingHandler -> CompileContext.resolveStore; 2026-10-21, the independent audit: lite
        // required a database); the included mapping itself is the normalizer's to find
        for (com.legend.model.MappingInclude inc : md.includes()) {
            for (com.legend.model.MappingInclude.StoreSubstitution sub : inc.substitutions()) {
                requireStore(sub.originalStore(), model);
                requireStore(sub.replacementStore(), model);
            }
        }
        for (MappingDefinition.ClassBinding cb : md.classBindings()) {
            requireMappedClass(md.qualifiedName(), cb.classFqn(), classifier);
            java.util.function.Supplier<String> site = () -> "mapping '" + md.qualifiedName()
                    + "' class binding for '" + cb.classFqn() + "'";
            functions.requireFunction(cb.functionFqn(), site);
            functions.requireShape(cb.functionFqn(),
                    f -> f.parameters().isEmpty() && functions.returnsClassMany(f),
                    site, "of the form (): Class[*]");
        }
        for (MappingDefinition.AssociationBinding ab : md.associationBindings()) {
            if (model.findAssociation(ab.associationFqn()).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, "mapping '" + md.qualifiedName()
                      + "' binds unknown association '" + ab.associationFqn() + "'");
            }
            java.util.function.Supplier<String> site = () -> "mapping '" + md.qualifiedName()
                    + "' association binding for '" + ab.associationFqn() + "'";
            functions.requireFunction(ab.predicateFunctionFqn(), site);
            functions.requireShape(ab.predicateFunctionFqn(),
                    f -> f.parameters().size() == 2 && FunctionCompiler.returnsBooleanOne(f),
                    site, "of the form (source, target): Boolean[1]");
        }
    }

    /** {@link #checkMapping} for a mapping waiting for its expansion (the normalizer on demand): its includes'
     *  substitutions name stores, and each type it maps is a class (a name that is no type at all was refused with
     *  the functions above), by checkMapping's own words. The binding table's functions, which checkMapping also asks
     *  for, are its expansion's, whose shapes are fixed by construction. */
    private static void checkWaitingMapping(com.legend.model.MappingExpansion waiting, ModelBuilder model,
            TypeClassifier classifier) {
        for (String store : waiting.substitutedStores()) {
            requireStore(store, model);
        }
        for (String mapped : waiting.mappedClasses()) {
            requireMappedClass(waiting.mappingFqn(), mapped, classifier);
        }
    }

    /** A type a mapping maps is a class: its kind, not its catalog entry (the native catalog lists the primitives
     *  among its classes, and what reads a mapping's sets holds no class for one). */
    static void requireMappedClass(String mappingFqn, String mapped, TypeClassifier classifier) {
        if (!(classifier.findType(mapped).orElse(null) instanceof com.legend.compiler.element.type.Type.ClassType)) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                    "mapping '" + mappingFqn + "' binds unknown class '" + mapped + "'");
        }
    }

    private static String realizedFqn(Realization r, String liftedFqn) {
        return r instanceof Realization.Ref ref ? ref.functionFqn() : liftedFqn;
    }

    // ====================================================================
    // D6b frontend-leniency batch: checks below reject models the engine
    // rejects at compile but that previously slid through to a lazy crash
    // (StackOverflow on cyclic extends), a silent last-wins, or wrong SQL.
    // ====================================================================

    /** Protocol multiplicity bounds must be well-formed ({@code [2..1]}
     * previously surfaced lazily as a bare IllegalArgumentException). */
    private static void requireValidBounds(
            com.legend.protocol.Multiplicity m, java.util.function.Supplier<String> site) {
        try {
            TypeClassifier.multiplicity(m);
        } catch (IllegalArgumentException e) {
            throw new com.legend.error.ModelException(
                    com.legend.error.LegendCompileException.Phase.MODEL,
                    site.get() + ": invalid multiplicity — " + e.getMessage());
        }
    }

    /** legend-pure's EnumerationValidator: "Enumeration E has duplicate values: X, Y". */
    private static void checkEnum(com.legend.model.EnumDefinition ed) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.Set<String> duplicated = new java.util.TreeSet<>();
        for (String v : ed.values()) {
            if (!seen.add(v)) {
                duplicated.add(v);
            }
        }
        if (!duplicated.isEmpty()) {
            // every duplicated value, sorted, as legend-pure's EnumerationValidator names them
            throw new com.legend.error.ModelException(
                    com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.DUPLICATE_ENUM_VALUE,
                    List.of(ed.qualifiedName(), String.join(", ", duplicated)));
        }
    }

    /** Inheritance must be acyclic — a cycle previously compiled fine and
     * blew the stack only when the class was DEMANDED. Walks resolved
     * supers ({@code headFqn} + classDef lookup); unresolvable heads are
     * the classify checks' concern, not this walk's. */
    private static void checkInheritanceAcyclic(ModelBuilder model,
            TypeClassifier classifier,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink,
            java.util.function.Predicate<Object> fresh) {
        // a prior layer cannot reach a graph class (it was checked alone),
        // so every cycle through a graph class starts at one
        java.util.Set<String> acyclic = new java.util.HashSet<>();
        model.classes().filter(fresh).forEach(cd -> withElement(cd.qualifiedName(),
                () -> walkSupers(cd, classifier,
                        new java.util.LinkedHashSet<>(), acyclic), wallSink));
    }

    private static void walkSupers(ClassDefinition cd, TypeClassifier classifier,
            java.util.LinkedHashSet<String> path, java.util.Set<String> acyclic) {
        String fqn = cd.qualifiedName();
        if (acyclic.contains(fqn)) {
            return;
        }
        if (!path.add(fqn)) {
            throw new com.legend.error.ModelException(
                    com.legend.error.LegendCompileException.Phase.MODEL,
                    "Inheritance cycle: "
                            + String.join(" -> ", path) + " -> " + fqn);
        }
        for (com.legend.protocol.TypeExpression sup : cd.superClasses()) {
            String supFqn;
            try {
                supFqn = TypeClassifier.headFqn(sup);
            } catch (com.legend.error.ModelException e) {
                continue; // malformed head — checkClass's classify reports it
            }
            classifier.classDef(supFqn)
                    .ifPresent(sc -> walkSupers(sc, classifier, path, acyclic));
        }
        path.remove(fqn);
        acyclic.add(fqn);
    }

    /**
     * Ghost store cross-refs: every {@code ColumnRef} inside a join or
     * filter condition must name a table (or view) declared in the
     * database's include closure, and a column declared ON that table —
     * previously accepted and shipped as SQL that failed (or silently
     * misbehaved) in the database. Conservative by design: {@code
     * &lcub;target&rcub;} refs and refs whose home cannot be resolved
     * unambiguously (explicit foreign {@code databaseName}) are SKIPPED,
     * never false-positived.
     */
    private static void checkDatabase(com.legend.model.DatabaseDefinition db,
            ModelBuilder model) {
        for (String include : db.includes()) {
            if (model.findDatabase(include).isEmpty()) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING, List.of("database", include));
            }
        }
        // a table's own declaration first, as both upstream compilers build a database's tables before its joins
        for (var td : db.tables()) {
            checkMilestoningColumns(td);
            checkMilestoningColumnTypes(db, td);
        }
        // the stereotypes and tagged values on its store elements, as legend-engine resolves them when it compiles
        // the database (DatabaseDefinition.StoreAnnotation): legend-pure refuses a database's too, and has no grammar
        // for a schema's, a table's or a view's. A column's is legend-engine's own rule (legend-pure compiles a
        // column's stereotype), held where its edition's rules are (EngineRules)
        for (var annotation : db.annotations()) {
            if (annotation.site() != com.legend.model.DatabaseDefinition.StoreAnnotation.Site.COLUMN) {
                requireAnnotations(annotation.stereotypes(), annotation.taggedValues(), model);
            }
        }
        // each operation's names first, then legend-engine's rules of an array operation, which read a column's type
        for (var j : db.joins()) {
            checkStoreRefs(db, model, j.operation(), "join '" + j.name() + "'");
            com.legend.compiler.RelationalArrayRules.check(j.operation(), db.qualifiedName(), model);
            checkJoinTables(db, j, model);
        }
        for (var f : db.filters()) {
            checkStoreRefs(db, model, f.condition(), "filter '" + f.name() + "'");
            com.legend.compiler.RelationalArrayRules.check(f.condition(), db.qualifiedName(), model);
            checkFilterIsACondition(db, f);
        }
        for (var f : db.multiGrainFilters()) {
            checkStoreRefs(db, model, f.condition(),
                    "multigrain filter '" + f.name() + "'");
            com.legend.compiler.RelationalArrayRules.check(f.condition(), db.qualifiedName(), model);
        }
        // a view's own errors are its record's (ViewRecord), read by the view's lift before this phase
    }

    /**
     * A filter's condition is a condition: a comparison, a logical operation, a null test or a function call, never a
     * bare column or literal. Every filter a database declares, whether a mapping reads it or not, as both upstreams
     * refuse one (legend-pure's parser wants an operator after a column or a literal; legend-engine's compiler casts
     * the condition to an operation and fails). An upstream edition's compile route types no condition written in the
     * relational language (the normalizer on demand, the design's amendment of 2026-12-18): until then typing a
     * set's function found a filter the set read that was not Boolean, and one no set read compiled. A function's result is not
     * looked at, as neither upstream looks: a filter calling one that is not Boolean is refused where a query reads
     * its set.
     */
    private static void checkFilterIsACondition(com.legend.model.DatabaseDefinition db,
            com.legend.model.DatabaseDefinition.FilterDefinition f) {
        com.legend.model.RelationalOperation condition = f.condition();
        while (condition instanceof com.legend.model.RelationalOperation.Group g) {
            condition = g.inner();
        }
        boolean isCondition = switch (condition) {
            case com.legend.model.RelationalOperation.Comparison c -> true;
            case com.legend.model.RelationalOperation.BooleanOp b -> true;
            case com.legend.model.RelationalOperation.IsNull n -> true;
            case com.legend.model.RelationalOperation.IsNotNull n -> true;
            case com.legend.model.RelationalOperation.FunctionCall fc -> true;
            case com.legend.model.RelationalOperation.JoinNavigation jn -> true;
            case com.legend.model.RelationalOperation.Group g -> true;
            case com.legend.model.RelationalOperation.ColumnRef cr -> false;
            case com.legend.model.RelationalOperation.TargetColumnRef tr -> false;
            case com.legend.model.RelationalOperation.Literal l -> false;
            case com.legend.model.RelationalOperation.ArrayLiteral a -> false;
            case com.legend.model.RelationalOperation.Lambda l -> false;
            case com.legend.model.RelationalOperation.LambdaParam lp -> false;
        };
        if (!isCondition) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.FILTER_NOT_A_CONDITION, List.of(f.name(), db.qualifiedName()));
        }
    }

    /**
     * A join's condition names one table or two (legend-engine's rule when it compiles a database:
     * HelperRelationalBuilder.processDatabaseJoinSecondPass, at the pin): none is refused, more than two is refused, and
     * one only as a directed self join, its other side written {@code {target}}. Every join a database declares, whether
     * a mapping uses it or not (the normalizer on demand, 2026-12-16, the user: "yeah that is a user error so should
     * be compile error right?"). The tables are counted as both upstreams count them: a join navigation inside the
     * condition is not the join's own (legend-engine reads its terminal with an alias map of its own; legend-pure's
     * DatabaseProcessor.scanOperation does not enter it: the second audit of PR #323, M2, 2026-12-17). A
     * {@code {target}} counts anywhere in the condition, as legend-engine collects it (a navigation's terminal
     * shares its self join targets); legend-pure's scan would not see one written inside a navigation, a spelling
     * nothing writes, where lite keeps main's and legend-engine's answer.
     */
    private static void checkJoinTables(com.legend.model.DatabaseDefinition db,
            com.legend.model.DatabaseDefinition.JoinDefinition j, ModelBuilder model) {
        ModelBuilder.IndexedJoin read = model.indexedJoin(db.qualifiedName(), j.name());
        if (read == null || read.definition() != j) {
            read = ModelBuilder.IndexedJoin.of(j);   // a later join of its database has its name
        }
        int tables = read.tables().size();
        if (read.navigates()) {
            java.util.Set<String> own = new java.util.LinkedHashSet<>();
            ownTables(j.operation(), own);
            tables = own.size();
        }
        com.legend.error.CompileKind kind = tables == 0 ? com.legend.error.CompileKind.JOIN_NO_TABLE
                : tables > 2 ? com.legend.error.CompileKind.JOIN_MANY_TABLES
                : tables == 1 && !read.target() ? com.legend.error.CompileKind.JOIN_UNDIRECTED_SELF
                : null;
        if (kind != null) {
            throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL, kind,
                    List.of(j.name(), db.qualifiedName()));
        }
    }

    /** The tables {@code op}'s column references read, as spelled, outside any join navigation in it. */
    private static void ownTables(com.legend.model.RelationalOperation op, java.util.Set<String> sink) {
        if (op instanceof com.legend.model.RelationalOperation.ColumnRef cr) {
            sink.add(cr.table());
        } else if (!(op instanceof com.legend.model.RelationalOperation.JoinNavigation)) {
            for (com.legend.model.RelationalOperation child : op.children()) {
                ownTables(child, sink);
            }
        }
    }

    /** A milestoning clause's column the table does not declare, the first as written: the model's error, as both
     *  upstream compilers refuse it, a mapping reading the table or not. Until 2026-12-20 lite read a milestoning
     *  name as a column of its table whether the table declared it or not. A column declared in quotes is none a
     *  clause can name: both compilers keep a declaration's quotes in the column's name, and a clause writes a bare
     *  identifier (their parsers refuse a quoted one), so {@code "FROM_Z" DATE} with {@code BUS_FROM = FROM_Z} is
     *  refused by both (run 2026-12-20, after the audit's second nit). */
    private static void checkMilestoningColumns(com.legend.model.DatabaseDefinition.TableDefinition td) {
        var m = td.milestoning();
        if (m == null) {
            return;
        }
        for (String name : m.columns()) {
            boolean declared = false;
            for (var c : td.columns()) {
                declared |= c.name().equals(name) && !c.quoted();
            }
            if (!declared) {
                throw new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MILESTONING_COLUMN_MISSING, List.of(name));
            }
        }
    }

    /**
     * A milestoning date column must hold a date: one declared OTHER or DISTINCT is a String READ AS
     * TEXT (StoreCompiler.columnType), and comparing dates as text is silently wrong -- refused, by name
     * (docs/STORE_TYPES_HOMEWORK_2026_10_02.md, decision 5).
     */
    private static void checkMilestoningColumnTypes(com.legend.model.DatabaseDefinition db,
            com.legend.model.DatabaseDefinition.TableDefinition td) {
        var m = td.milestoning();
        if (m == null) {
            return;
        }
        // the two slots, which are what plans a temporal query: where a dimension is written twice its first clause
        // is compared by nothing, and both upstream compilers compile a milestoning column that is no date
        var b = m.business();
        var p = m.processing();
        for (String mc : new String[] {
                b == null ? null : b.from(), b == null ? null : b.thru(),
                b == null ? null : b.snapshotDate(),
                p == null ? null : p.in(), p == null ? null : p.out(),
                p == null ? null : p.snapshotDate()}) {
            for (var c : td.columns()) {
                if (c.name().equals(mc) && (c.dataType() instanceof com.legend.model.RelationalDataType.Other
                        || c.dataType() instanceof com.legend.model.RelationalDataType.Distinct)) {
                    throw new com.legend.error.ModelException(
                            com.legend.error.LegendCompileException.Phase.MODEL,
                            "The milestoning column '" + mc + "' of table '" + td.name() + "' in database '"
                                    + db.qualifiedName() + "' is declared " + c.dataType().getClass().getSimpleName()
                                    + ": a milestoning date must be a DATE or TIMESTAMP column");
                }
            }
        }
    }

    /** Every column {@code op} names, checked against the database: a join's condition, a filter's, a view's
     *  operation ({@link ViewRecord}). */
    static void checkStoreRefs(com.legend.model.DatabaseDefinition db,
            ModelBuilder model, com.legend.model.RelationalOperation op,
            String site) {
        if (op instanceof com.legend.model.RelationalOperation.ColumnRef cr) {
            // An explicit FOREIGN database qualifier resolves through
            // model-level lookup subtleties this pass doesn't own — skip.
            if (cr.databaseName() == null
                    || cr.databaseName().equals(db.qualifiedName())) {
                checkColumnRef(db, model, cr, site);
            }
        }
        for (com.legend.model.RelationalOperation child : op.children()) {
            checkStoreRefs(db, model, child, site);
        }
    }

    private static void checkColumnRef(com.legend.model.DatabaseDefinition db,
            ModelBuilder model,
            com.legend.model.RelationalOperation.ColumnRef cr, String site) {
        var table = model.findTableDefinition(db.qualifiedName(), cr.table());
        if (table.isPresent()) {
            if (!hasColumn(table.get(), cr.column())) {
                throw new com.legend.error.ModelException(
                        com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING_STORE_COLUMN,
                        List.of(cr.column(), table.get().name()));
            }
            return;
        }
        var view = model.findView(db.qualifiedName(), cr.table());
        if (view.isPresent()) {
            boolean hit = view.get().columnMappings().stream()
                    .anyMatch(cm -> cm.name().equals(cr.column()));
            if (!hit) {
                throw new com.legend.error.ModelException(
                        com.legend.error.LegendCompileException.Phase.MODEL,
                        com.legend.error.CompileKind.MISSING_STORE_COLUMN,
                        List.of(cr.column(), view.get().name()));
            }
            return;
        }
        String schema = cr.table().contains(".") ? cr.table().substring(0, cr.table().lastIndexOf('.')) : "default";
        String dbName = com.legend.protocol.Protocol.splitFqn(db.qualifiedName())[1];
        // the SCHEMA first, as legend-pure's DatabaseProcessor.findTableForAlias decides (its schemaExists: the default
        // schema always, else one the database or an include declares; the BE audit 3's S1, 2026-11-21)
        if (!schema.equals("default") && !schemaDeclared(model, db.qualifiedName(), schema, new java.util.HashSet<>())) {
            throw new com.legend.error.ModelException(
                    com.legend.error.LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.MISSING_STORE_SCHEMA, List.of(schema, dbName));
        }
        throw new com.legend.error.ModelException(
                com.legend.error.LegendCompileException.Phase.MODEL,
                com.legend.error.CompileKind.MISSING_STORE_TABLE, List.of(
                        cr.table().contains(".") ? cr.table().substring(cr.table().lastIndexOf('.') + 1) : cr.table(),
                        schema, dbName));
    }

    /** Whether {@code dbFqn} or a database it includes declares the schema {@code name} (legend-pure's schemaExists). */
    private static boolean schemaDeclared(ModelBuilder model, String dbFqn, String name, java.util.Set<String> seen) {
        if (!seen.add(dbFqn)) {
            return false;
        }
        var db = model.findDatabase(dbFqn);
        return db.isPresent() && (db.get().schemas().stream().anyMatch(s -> s.name().equals(name))
                || db.get().includes().stream().anyMatch(inc -> schemaDeclared(model, inc, name, seen)));
    }

    /** A column the table declares, by bare name (a reference and a declaration both keep the bare name; quoting
     * is a spelling — model.RelationalIdentifier). A milestoning clause's name is no column of its own: it is held
     * to the declarations too ({@link #checkMilestoningColumns}). */
    private static boolean hasColumn(
            com.legend.model.DatabaseDefinition.TableDefinition td, String name) {
        for (var c : td.columns()) {
            if (c.name().equals(name)) {
                return true;
            }
        }
        return false;
    }

}
