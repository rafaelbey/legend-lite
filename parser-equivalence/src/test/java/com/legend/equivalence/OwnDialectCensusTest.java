// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.equivalence;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE OWN-TEST DIALECT CENSUS (provenance routing, user directive
 * 2026-08-12): lite's OWN corpus should compile at LEGEND_LITE — exact
 * engine plus the DECLARED extensions and nothing more. This census
 * measures the distance: every own-corpus snippet the PLATFORM surface
 * accepts is parsed again at LEGEND_LITE; a refusal means either an
 * UNDECLARED extension (declare it in OWN_CORPUS_DECISIONS or burn it)
 * or platform machinery masquerading as a user test (relocate it).
 *
 * <p>ASSERTED (the user's quarantined-set design, 2026-08-12): LITE-
 * refused rows must live in PLATFORM parser tests; LITE-accepts/ENGINE-
 * refuses rows must live in the MARKED extension-test hosts. Reports to
 * {@code target/own-dialect-census.tsv}.
 */
class OwnDialectCensusTest {

    /** Tests OF the platform parser itself — their snippets exercise
     *  platform dialect BY PURPOSE (they test parseLegendPlatform); the
     *  census excuses rows hosted here. Shrink-only. */
    private static final java.util.Set<String> PLATFORM_TEST_HOSTS =
            java.util.Set.of("ElementParserTest.java", "LexerTest.java",
                    "SectionGrammarRegistryTest.java",
                    "TdsLambdaProbeTest.java", "ProbeWireShapes.java",
                    "TypeCheckerTest.java",
                    "PlatformInliningTest.java", "CompileFunctionTest.java",
                    // NEGATIVE differential fixtures — rows built to
                    // REFUSE on purpose (verdict/byte/message parity
                    // gates); not own-dialect code
                    "AdversarialParityTest.java", "MessageParityTest.java");

    /** THE MARKED EXTENSION-TEST SET (user directive 2026-08-12): the
     *  only hosts allowed to carry snippets that pass at LEGEND_LITE and
     *  fail at LEGEND_ENGINE — i.e. tests of the DECLARED extensions.
     *  Shrink-only; a new host here is a reviewed declaration that a
     *  test exercises extension grammar. */
    private static final java.util.Set<String> EXTENSION_TEST_HOSTS =
            java.util.Set.of(
                    // LITE-DESIGN-function-types-generics (§11)
                    "UserFunctionIntegrationTest.java",
                    "UserCallInlinerTest.java", "CompileFunctionTest.java",
                    "TypeCheckerTest.java",
                    // LITE-DESIGN mapping-as-function / inline-association
                    // / sqlite (§6, §8, §9) pin hosts — json-column-get
                    // (§7) RETIRED 2026-08-12: respelled to the engine's
                    // extractFromSemiStructured (probe json-get-spelling)
                    "ElementParserTest.java", "MappingNormalizerTest.java",
                    "LegacyCleanSheetConvergenceTest.java",
                    // ModelNormalizerTest REMOVED 2026-08-16 (F3.7): it
                    // hosted zero extension rows — a stale declaration
                    "PureModelContextTest.java",
                    "CleanSheetProtocolShapeTest.java",
                    "SQLiteIntegrationTest.java",
                    // D4 variance pins (2026-08-21): the contravariance
                    // spec REQUIRES Function<{...}> parameter signatures
                    "VarianceD4Test.java",
                    // legacy routes as composition, step 1 (2026-09-13,
                    // REVIEWED): the hand-written function-form mapping
                    // whose Firm navigates a two-set Person through one
                    // several-route legacyNavigate — mapping-as-function
                    // grammar by design (docs/LEGACY_ROUTES_AS_COMPOSITION)
                    "RoutedNavigateTest.java",
                    // IQ island, 2026-10-14 (REVIEWED): the #IQ{...}# island
                    // in a model's function, the declared extension
                    // LITE-DESIGN-iq-island (OWN_CORPUS_DECISIONS §14)
                    "IqIslandRoundTripTest.java",
                    // the reference checks, 2026-10-21 (REVIEWED): the wrong-arity cases' generic class, the
                    // declared extension LITE-DESIGN-function-types-generics (§11) by purpose
                    "ReferenceIntegrityTest.java",
                    // lite's own Kafka connection read as lite's own JSON (docs/ONE_CONNECTION_DESK_2026_10_28.md D1;
                    // on main 2026-12-18, phase 1 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md), the declared extension
                    // LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16); and a Deephaven connection read the same way
                    // (2026-12-18, phase 2 of that plan, its first unit), the declared extension
                    // LITE-DESIGN-deephaven-backend (OWN_CORPUS_DECISIONS §15)
                    "PureV1ApiTest.java",
                    // a runtime that binds lite's own Kafka connection beside a database (2026-12-18, PR #339's audit:
                    // which connection a query runs on), the declared extension LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16)
                    "SourceConnectionsInARuntimeTest.java",
                    // the desk's data products, 2026-10-29 (REVIEWED): Legend's ###Lakehouse Ingest read by lite's own
                    // grammar, the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "LakehouseIngestTest.java",
                    // an ingest's dataset read by name (#I{ingest.DATASET}#), 2026-12-22 (the user signed
                    // docs/designs/2026-12-22-lakehouse-end-to-end.md, its step 1): its model's two ingests, the
                    // declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "IngestAccessorTest.java",
                    // DataCube on Postgres through lite's server, 2026-12-26 (step 3 of
                    // docs/designs/2026-12-26-query-from-anywhere.md, signed by the user that day): its model, an ingest
                    // and the Deployment that lands it, the declared extension LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16)
                    "KerberosDataCubePostgresTest.java",
                    // Snowflake through lite's server, 2026-12-26 (step 6 of the same page): its model, two ingests and the
                    // Deployment that lands them, the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "SnowflakeTokenTest.java",
                    // the load command, 2026-12-22 (step 2 of docs/designs/2026-12-22-lakehouse-end-to-end.md): its model, an
                    // ingest and the Deployments
                    // that land it, the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "LoadCommandTest.java",
                    // the server program's `rights`, 2026-12-30 (docs/designs/2026-12-28-who-makes-and-who-loads.md, point 6,
                    // signed by the user on 2026-12-28): an ingest and its Deployments, the same extension
                    "RightsCommandTest.java",
                    // another team's product, asked through its data space, 2026-12-30
                    // (docs/designs/2026-12-29-teams-use-each-others-models.md): its one model, a team's ###Lakehouse
                    // ingest and Deployment and the ###DataProduct on them
                    "AskedThroughADataSpaceTest.java",
                    // the check command, 2026-12-27 (docs/designs/2026-12-24-data-quality-rules.md, signed by the user on
                    // 2026-12-26, its pull request (c)): its model, an ingest, the Deployments that land it and a function
                    // over its dataset, which a class is mapped to, the declared extension LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16)
                    "CheckCommandTest.java",
                    // materialized views typed by their functions, 2026-12-24 (the first pull request of step 2 of
                    // docs/designs/2026-12-24-materialized-views-and-availability.md, signed by the user that day):
                    // its stores, a database that includes three ingests, the declared extension LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16)
                    "MaterializedViewTest.java",
                    // classes over a dataset asked with their dates, 2026-12-26 (step 1 of
                    // docs/designs/2026-12-26-bitemporal-milestoning.md, signed by the user that day): its model, two
                    // ingests and the Deployments that land them, the declared extension LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16)
                    "DatedClassTest.java",
                    // a view and a data product read only what an ingest makes, 2026-12-27 (step 1 of
                    // docs/designs/2026-12-26-any-query-as-a-view-or-a-product.md, signed by the user on 2026-12-26): its
                    // model, two ingests, data products over their tables and Deployments, the declared extension
                    // LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "OnlyLoadedTablesTest.java",
                    // the tables a Deployment keeps in a catalog, 2026-12-28 (step 2 of
                    // docs/designs/2026-12-27-iceberg-tables.md, signed by the user that day): lite's own connection to a
                    // catalog of Iceberg tables, the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "HistoryPlannerTest.java",
                    // the load command into such a catalog, 2026-12-28 (the same step): its model, an ingest and the
                    // Deployment that lands it, the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16)
                    "LoadIntoACatalogDuckDbTest.java",
                    // the deployment program, 2026-11-15 (REVIEWED, found by the gate's parser_parity run): the planner
                    // tests' models over the declared extension LITE-DESIGN-lakehouse (OWN_CORPUS_DECISIONS §16) --
                    // ingests landing from topics and files, a Deployment and lite's own Kafka, Files and Simulated
                    // connections (deployment-element, drop-location-connection, simulated-source-connection); IngestTopicsTest and DuckDbIngestPlansTest since B1 and C0, which
                    // this lane had not run since
                    "DeploymentPlannerTest.java", "DuckDbIngestPlansTest.java", "IngestTopicsTest.java",
                    // the planner's deephaven door, 2026-12-18 (phase 4 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md,
                    // its first unit, PR #356): the boundary walk's model of a topic landed on a Deephaven server by a
                    // Deployment, lite's own Kafka connection beside it, the declared extensions LITE-DESIGN-lakehouse
                    // (OWN_CORPUS_DECISIONS §16) and LITE-DESIGN-deephaven-backend (§15)
                    "BoundaryRequestsAreClosedTest.java",
                    // a function-form mapping over a library including the library's mapping, 2026-12-21 (PR #413's
                    // second review; the user's standing word of 2026-11-24, "parser bumps are always okay"): the
                    // declared extension LITE-DESIGN-mapping-as-function, the include read as the one text reads it
                    "IncludeDataSpaceTest.java",
                    // a function-form mapping defined twice, 2026-12-21 (PR #416, the user's "2 yes fix"; the user's
                    // standing word of 2026-11-24, "parser bumps are always okay"): the declared extension
                    // LITE-DESIGN-mapping-as-function, refused as "Duplicated element" as a DSL mapping is
                    "IncludeRulesTest.java",
                    // the kept base, 2026-12-19 (phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit;
                    // the user's standing word of 2026-11-24, "parser bumps are always okay"): the guard's model, a
                    // grid's base planned on a Deephaven connection, the declared extension
                    // LITE-DESIGN-deephaven-backend (OWN_CORPUS_DECISIONS §15)
                    "KeptBaseTest.java",
                    // overloads by a relation's column type, 2026-11-03 (REVIEWED, register S146, the user's 2a): a
                    // user function's id spelling its relation's columns, its fixture two such overloads
                    "SignatureMangleTest.java",
                    // the equality rule over functions generic over relations, 2026-11-26 (REVIEWED, register S112, the
                    // user's "Still A": only lite's dialect admits a user function's type parameters): each model
                    // holds a function whose body is typed into its call, which is where a comparison across types
                    // written in the query must keep the query's answer (B3 step 5a's review, M1: the first, on the
                    // branch since 2026-11-25 and never declared, so both guards were red; the edition program's
                    // step 2b and its audit: the other two)
                    "CrossTypeComparisonsTest.java", "CrossTypeRuleTest.java", "PureComparisonsTest.java",
                    // the one-edition proof, 2026-12-02 (proof only, not for landing; the user's standing word of
                    // 2026-11-24, "parser bumps are always okay"): a library's code of another edition called from a
                    // query, each model a function generic over relations, the S112 extension above
                    "EditionMixingTest.java",
                    // a comparison's provenance in a body typed into its call, 2026-12-10 (heavy failures A1's follow-up,
                    // the S112 extension above; the user's standing word of 2026-11-24, "parser bumps are always okay"):
                    // one model of functions generic over relations, kept apart from the file's other models
                    "ComparisonProvenanceTest.java",
                    // a generic function's table let read twice lowered once, 2026-12-12 (PR #250, the lean SQL; the S112
                    // extension above; the user's standing word of 2026-11-24, "parser bumps are always okay")
                    "LetSharingTest.java",
                    // a table's first() written in a generic function, 2026-12-24 (PR #525's review; the S112 extension
                    // above; the user's standing word of 2026-11-24, "parser bumps are always okay"): one generic
                    // function, a piece apart from the file's model
                    "TableIsOneValueTest.java",
                    // a user-declared primitive's property read as its base's, 2026-12-17 (REVIEWED, PR #333, the
                    // normalizer on demand's step 2 fidelity; the user's standing word of 2026-11-24, "parser bumps are
                    // always okay"): legend-pure's `Primitive` declaration, the case legend-pure's own core_relational
                    // test model maps (Interaction_ExtendedPrimitives.id), kept to one model of the file
                    "MappingFidelityIntegrationTest.java");

    /** F3.7 per-host accounting, both directions EXACT: membership alone
     *  gave a 3,483-line file unbounded excuse capacity (audit §7.5). A
     *  changed count is a review event in the same commit; a host at
     *  zero everywhere is a stale declaration and leaves its set too. */
    private static final java.util.Map<String, Integer> PLATFORM_HOST_PINS =
            java.util.Map.of(   // measured 2026-08-16
                    "AdversarialParityTest.java", 7,
                    "ElementParserTest.java", 12,
                    "LexerTest.java", 1,
                    "MessageParityTest.java", 1,
                    "PlatformInliningTest.java", 1,
                    "ProbeWireShapes.java", 1,
                    "SectionGrammarRegistryTest.java", 2);

    private static final java.util.Map<String, Integer> EXTENSION_HOST_PINS =
            java.util.Map.ofEntries(   // measured 2026-08-16 (platform-set
                                       // hosts may carry extension rows too
                                       // — invariant 2 allows either set)
                    java.util.Map.entry("AdversarialParityTest.java", 1),
                    // 0 -> 3 (2026-12-02, the one-edition proof, proof only, with the host's declaration above): its
                    // three models of a library generic over relations (OwnCorpusConformanceTest's generics 14 -> 17)
                    java.util.Map.entry("EditionMixingTest.java", 3),
                    // 0 -> 1 (2026-12-10, heavy failures A1's follow-up, with the host's declaration above): its model of
                    // functions generic over relations (OwnCorpusConformanceTest's generics 17 -> 18)
                    java.util.Map.entry("ComparisonProvenanceTest.java", 1),
                    // 0 -> 1 (2026-12-12, PR #250, with the host's declaration above): its generic function's model
                    // (OwnCorpusConformanceTest's signatures 27 -> 28)
                    java.util.Map.entry("LetSharingTest.java", 1),
                    // 0 -> 1 (2026-12-24, PR #525's review, with the host's declaration above): its one generic function
                    // (OwnCorpusConformanceTest's generics 18 -> 19)
                    java.util.Map.entry("TableIsOneValueTest.java", 1),
                    // 0 -> 1 (2026-12-17, PR #333, with the host's declaration above): its model of user-declared
                    // primitives (OwnCorpusConformanceTest's PURE-DIALECT-primitive 0 -> 1)
                    java.util.Map.entry("MappingFidelityIntegrationTest.java", 1),
                    // 0 -> 1 each (2026-11-26, REVIEWED, with the hosts' declaration above): one model apiece
                    java.util.Map.entry("CrossTypeComparisonsTest.java", 1),
                    java.util.Map.entry("CrossTypeRuleTest.java", 1),
                    java.util.Map.entry("PureComparisonsTest.java", 1),
                    // 0 -> 1 (2026-09-08, REVIEWED, census batch 150): the
                    // unit-instance probe (cNeg: `-5 Mass~kilogram`) — the
                    // platform dialect now reads legend-pure's unit literal
                    // (newUnit(M~u, n)); the engine grammar refuses it, so
                    // the row is extension grammar by definition
                    java.util.Map.entry("ProbeWireShapes.java", 1),
                    java.util.Map.entry("CleanSheetProtocolShapeTest.java", 6),
                    // 0 -> 1 (2026-09-13, REVIEWED, composition step 1):
                    // the routed-navigate witness's one model
                    java.util.Map.entry("RoutedNavigateTest.java", 1),
                    // 2 -> 3 (2026-08-28, REVIEWED): the lambda-classifier
                    // witness (charter §4V) — the Function<{...}>-typed
                    // variable REJECTED by a FunctionDefinition<Any> formal
                    // (the lattice direction that keeps native refs out)
                    // cannot be spelled without a function-type parameter
                    // 3 -> 5 (2026-08-28, REVIEWED): audit fix-slice §4W —
                    // the router-execute and concatenateTemporalTdsQueries
                    // NEGATIVES (Function-carrier rejected by verbatim
                    // FunctionDefinition/LambdaFunction formals) each need
                    // a Function<{...}>-typed parameter spelling
                    // 5 -> 6 (2026-10-09, REVIEWED): the build rebuild's Phase 3 audit fix B1, a
                    // FunctionDefinition<{->Integer[*]}> parameter (OwnCorpusConformanceTest's 18 -> 19)
                    java.util.Map.entry("CompileFunctionTest.java", 6),
                    java.util.Map.entry("ElementParserTest.java", 17),
                    java.util.Map.entry(
                            "LegacyCleanSheetConvergenceTest.java", 4),
                    java.util.Map.entry("MappingNormalizerTest.java", 4),
                    java.util.Map.entry("MessageParityTest.java", 1),
                    java.util.Map.entry("PureModelContextTest.java", 3),
                    java.util.Map.entry("SQLiteIntegrationTest.java", 2),
                    java.util.Map.entry("TdsLambdaProbeTest.java", 1),
                    java.util.Map.entry("TypeCheckerTest.java", 1),
                    java.util.Map.entry("UserCallInlinerTest.java", 1),
                    // 6 -> 8 (2026-10-26, REVIEWED, docs/SEMANTICS_REGISTER.md S112): functions generic over
                    // relations, the extension this host declares (OwnCorpusConformanceTest's generics 8 -> 9 and
                    // signatures 16 -> 17); 8 -> 9 (2026-10-27, REVIEWED, S113): test::fromMean, a generic function
                    // dropping its working column with without (signatures 17 -> 18); 9 -> 10 (2026-10-27, REVIEWED,
                    // S112's hygiene): test::counted, a declared literal column kept by name (signatures 18 -> 19);
                    // 10 -> 11 (2026-10-27, REVIEWED, S114): test::meanOf, its window whole and its column read;
                    // 11 -> 12 (2026-10-27, REVIEWED, S112's hygiene of a nested call): test::offItsMean over
                    // test::meanOf, the nested call's output column the body's own (signatures 20 -> 21); 12 -> 13
                    // (2026-10-27, REVIEWED, S112's return check, the A4 review's 3): test::notATable, a body of no
                    // table refused (generics 9 -> 10); 13 -> 15 (2026-10-28, REVIEWED, options checked when the
                    // query compiles, docs/TIMESERIES_REVIEW_2026_10_25.md §20): test::statOf, an option an
                    // enumeration, and test::digestsOf, an enumeration's value passed on whole (signatures 21 -> 23);
                    // 15 -> 16 (2026-10-28, REVIEWED, enumeration mappings): test::ofFamily, a mapped enumeration's
                    // column filtered by a generic body (signatures 23 -> 24); 16 -> 17 (2026-10-28, REVIEWED, the
                    // second review): test::applyTo, a function-typed parameter (function-types 19 -> 20); 17 -> 19
                    // (2026-11-03, REVIEWED, docs/SEMANTICS_REGISTER.md S146, the user's 2a): aColumnsTypePicksTheOverload
                    // (test::pick<K> beside key:All, generics 10 -> 12 with SignatureMangleTest's) and
                    // aColumnSpecificationsColumnTypePicksTheOverload (ColSpec<(?:All)⊆T>, signatures 24 -> 25)
                    // 19 -> 20 (2026-11-27, the edition program's step 6): comparesTheCallersColumns
                    // (test::sameCols<T,A,B>, signatures 26 -> 27)
                    java.util.Map.entry("UserFunctionIntegrationTest.java", 20),
                    // D4 variance pins: the contravariance spec REQUIRES
                    // function-typed parameter signatures
                    // (Function<{Number[1]->String[1]}>) — pure-dialect
                    // grammar, host declared consciously
                    java.util.Map.entry("VarianceD4Test.java", 2),
                    // IQ island, 2026-10-14 (REVIEWED): one model whose
                    // function is an #IQ{...}# island (LITE-DESIGN-iq-island)
                    java.util.Map.entry("IqIslandRoundTripTest.java", 1),
                    // the reference checks, 2026-10-21 (REVIEWED): one generic class, the arity cases' subject; 1 -> 2
                    // the same day (the independent audit): a class extending its own type parameter, a crash's guard
                    java.util.Map.entry("ReferenceIntegrityTest.java", 2),
                    // 0 -> 1 (2026-12-18, phase 1 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, the lakehouse's
                    // connections; REVIEWED on claude/deephaven-3-browser 2026-12-10): its Kafka connection's model,
                    // lite's own (OWN_CORPUS_DECISIONS §16)
                    // 1 -> 2 (2026-12-18, phase 2 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit;
                    // REVIEWED on claude/deephaven-3-browser 2026-10-29): its Deephaven connection's model, lite's own
                    // (OWN_CORPUS_DECISIONS §15)
                    java.util.Map.entry("PureV1ApiTest.java", 2),
                    // 0 -> 1 (2026-12-18, PR #339's audit): its one model, a runtime binding a Kafka connection beside
                    // a database (OWN_CORPUS_DECISIONS §16)
                    java.util.Map.entry("SourceConnectionsInARuntimeTest.java", 1),
                    // the desk's data products, 2026-10-29 (REVIEWED): its two models, Legend's ###Lakehouse form and
                    // the desk's shapes
                    java.util.Map.entry("LakehouseIngestTest.java", 2),
                    // 0 -> 1 (2026-12-22, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 10 -> 11)
                    java.util.Map.entry("IngestAccessorTest.java", 1),
                    // 0 -> 1 (2026-12-22, with the host's declaration above): its model's ingest and deployments
                    // (OwnCorpusConformanceTest's lakehouse 14 -> 15)
                    java.util.Map.entry("LoadCommandTest.java", 1),
                    // 0 -> 1 (2026-12-30, with the host's declaration above): its one model
                    java.util.Map.entry("RightsCommandTest.java", 1),
                    // 0 -> 1 (2026-12-30, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 26 -> 27)
                    java.util.Map.entry("AskedThroughADataSpaceTest.java", 1),
                    // 0 -> 1 (2026-12-27, with the host's declaration above): its model's ingest, its deployments and the
                    // function over its dataset (OwnCorpusConformanceTest's lakehouse 21 -> 22)
                    java.util.Map.entry("CheckCommandTest.java", 1),
                    // 0 -> 1 (2026-12-28, with the host's declaration above): its connection to a catalog
                    // (OwnCorpusConformanceTest's lakehouse 23 -> 24)
                    java.util.Map.entry("HistoryPlannerTest.java", 1),
                    // 0 -> 1 (2026-12-28, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 24 -> 25)
                    java.util.Map.entry("LoadIntoACatalogDuckDbTest.java", 1),
                    // 0 -> 1 (2026-12-26, with the host's declaration above): its model's ingest and deployment
                    // (OwnCorpusConformanceTest's lakehouse 18 -> 19)
                    java.util.Map.entry("KerberosDataCubePostgresTest.java", 1),
                    // 0 -> 1 (2026-12-26, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 20 -> 21)
                    java.util.Map.entry("SnowflakeTokenTest.java", 1),
                    // 0 -> 1 (2026-12-24, with the host's declaration above): its stores, a database that includes
                    // the ingests its views are in and read (OwnCorpusConformanceTest's lakehouse 15 -> 16)
                    java.util.Map.entry("MaterializedViewTest.java", 1),
                    // 0 -> 1 (2026-12-26, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 19 -> 20)
                    java.util.Map.entry("DatedClassTest.java", 1),
                    // 0 -> 1 (2026-12-27, with the host's declaration above): its one model
                    // (OwnCorpusConformanceTest's lakehouse 22 -> 23)
                    java.util.Map.entry("OnlyLoadedTablesTest.java", 1),
                    // the deployment program, 2026-11-15 (REVIEWED on claude/deephaven-3-browser; on main 2026-12-18,
                    // phase 1 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md): DeploymentPlannerTest's two models as the
                    // tab's cut has them (the branch's four: its Deephaven targets' two stay there); IngestTopicsTest's
                    // and DuckDbIngestPlansTest's stores
                    // 2 -> 3 (2026-12-18, phase 4 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit, PR
                    // #356; REVIEWED on claude/deephaven-3-browser 2026-11-15): the Deephaven server's models, back
                    // with the server's half of the planner
                    // 3 -> 5 and 1 -> 2 (2026-12-22, PR #430, step 1 of docs/designs/2026-12-22-lakehouse-end-to-end.md):
                    // each one's model of a query on a deployment, and a deployment on a connection that maps its
                    // tables (OwnCorpusConformanceTest's lakehouse 11 -> 14)
                    // 5 -> 6 (2026-12-25, step 4 (f) of
                    // docs/designs/2026-12-24-materialized-views-and-availability.md): its model of the materialized
                    // views a Deephaven server's plan makes (OwnCorpusConformanceTest's lakehouse 17 -> 18)
                    java.util.Map.entry("DeploymentPlannerTest.java", 6),
                    // 2 -> 3 (2026-12-25, step 4 (e) of
                    // docs/designs/2026-12-24-materialized-views-and-availability.md): its model of materialized
                    // views deployed on a live target (OwnCorpusConformanceTest's lakehouse 16 -> 17)
                    java.util.Map.entry("DuckDbIngestPlansTest.java", 3),
                    java.util.Map.entry("IngestTopicsTest.java", 1),
                    // 0 -> 1 (2026-11-03, REVIEWED, S146): the id-spelling fixture, two overloads by a column's type
                    java.util.Map.entry("SignatureMangleTest.java", 1),
                    // 0 -> 1 (2026-12-18, phase 4 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit, PR
                    // #356): the deephaven door's model, a Deployment to a Deephaven server (OWN_CORPUS_DECISIONS §16)
                    java.util.Map.entry("BoundaryRequestsAreClosedTest.java", 1),
                    // 0 -> 1 (2026-12-19, phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit, with
                    // the host's declaration above): the kept base's model, a Deephaven connection
                    // (OwnCorpusConformanceTest's deephaven-backend 1 -> 2)
                    java.util.Map.entry("KeptBaseTest.java", 1),
                    // 0 -> 1 (2026-12-21, PR #413's second review, with the host's declaration above): its function-form
                    // mapping over a library (OwnCorpusConformanceTest's mapping-as-function 21 -> 22)
                    // 1 -> 2 (2026-12-21, PR #416, the user's "2 yes fix"): a function-form mapping under the name of a
                    // library's mapping, refused as "Duplicated element" (mapping-as-function 22 -> 24 with
                    // IncludeRulesTest's)
                    java.util.Map.entry("IncludeDataSpaceTest.java", 2),
                    // 0 -> 1 (2026-12-21, PR #416, with the host's declaration above): its function-form mapping
                    // defined twice, beside a DSL mapping of its name, and under a class's name
                    java.util.Map.entry("IncludeRulesTest.java", 1));

    private static String hostOf(String id) {
        String f = id.substring(id.lastIndexOf('/') + 1);
        int cut = f.indexOf('#');
        return cut < 0 ? f : f.substring(0, cut);
    }

    @Test
    void ownCorpusAtLegendLite() throws Exception {
        List<Corpus.Source> own = new ArrayList<>();
        for (String module : List.of("core", "parser-equivalence", "pct")) {
            own.addAll(InlineSnippets.extract(module,
                    "lite-" + module, InlineSnippets.OWN_DECL));
        }
        org.junit.jupiter.api.Assertions.assertTrue(!own.isEmpty(), "no own corpus found");

        int platformAccepts = 0;
        int liteAccepts = 0;
        int engineAccepts = 0;
        List<String> rows = new ArrayList<>();
        List<String> extensionRows = new ArrayList<>();
        Map<String, Integer> byMsg = new TreeMap<>();
        for (Corpus.Source s : own) {
            boolean platform;
            try {
                Surfaces.platform(s.text());
                platform = true;
                platformAccepts++;
            } catch (Throwable t) {
                platform = false;
            }
            if (!platform) {
                continue;               // not even platform-parseable — not this census's row
            }
            boolean engine = accepts(() -> Surfaces.engine(s.text()));
            if (engine) {
                engineAccepts++;
            }
            boolean lite = false;
            try {
                Surfaces.lite(s.text());
                liteAccepts++;
                lite = true;
            } catch (Throwable t) {
                Throwable r = t;
                while (r.getCause() != null && r.getCause() != r) {
                    r = r.getCause();
                }
                String m = String.valueOf(r.getMessage())
                        .replaceAll("\\s+", " ").trim();
                String key = m.length() > 70 ? m.substring(0, 70) : m;
                byMsg.merge(key, 1, Integer::sum);
                rows.add(s.id() + "\t" + (m.length() > 160
                        ? m.substring(0, 160) : m));
            }
            if (lite && !engine) {
                extensionRows.add(s.id());
            }
        }
        // THE INVARIANTS (quarantined, marked, ratcheted):
        // (1) a LITE-refused row must be hosted in a PLATFORM parser test
        List<String> unquarantined = rows.stream()
                .filter(r -> !PLATFORM_TEST_HOSTS.contains(
                        hostOf(r.substring(0, r.indexOf('\t')))))
                .toList();
        // (2) a LITE-accepts/ENGINE-refuses row must be hosted in a
        // MARKED extension test (or a platform parser test)
        List<String> unmarkedExtension = extensionRows.stream()
                .filter(id -> !EXTENSION_TEST_HOSTS.contains(hostOf(id))
                        && !PLATFORM_TEST_HOSTS.contains(hostOf(id)))
                .toList();

        StringBuilder b = new StringBuilder();
        b.append("# OWN-TEST DIALECT CENSUS — platform-accepted own snippets that LEGEND_LITE refuses\n");
        b.append("# platform-accepts ").append(platformAccepts)
                .append(" | LEGEND_LITE-accepts ").append(liteAccepts)
                .append(" | LEGEND_ENGINE-accepts ").append(engineAccepts)
                .append(" | census ").append(rows.size()).append('\n');
        byMsg.forEach((k, v) -> b.append("#   ").append(v).append("x  ")
                .append(k).append('\n'));
        b.append("# id\trefusal\n");
        rows.sort(String::compareTo);
        rows.forEach(r -> b.append(r).append('\n'));
        Files.writeString(com.legend.testing.TestOutputs.file("own-dialect-census.tsv"),
                b.toString());
        System.out.println("own-dialect census: " + platformAccepts
                + " platform-accepted, " + liteAccepts + " LITE-accepted, "
                + engineAccepts + " ENGINE-accepted, " + rows.size()
                + " census rows — " + byMsg);
        assertTrue(platformAccepts > 0, "the own corpus did not load");
        assertTrue(unquarantined.isEmpty(),
                () -> "own snippets REFUSED at LEGEND_LITE outside the"
                        + " platform parser tests — an undeclared extension"
                        + " or misplaced platform machinery:\n  "
                        + String.join("\n  ", unquarantined.subList(0,
                                Math.min(10, unquarantined.size()))));
        assertTrue(unmarkedExtension.isEmpty(),
                () -> "own snippets using EXTENSION grammar outside the"
                        + " MARKED extension-test hosts — declare the host"
                        + " or fix the test:\n  "
                        + String.join("\n  ", unmarkedExtension.subList(0,
                                Math.min(10, unmarkedExtension.size()))));
        // F3.7: per-host EXACT accounting (stale-row + total, the
        // FixtureCorpusParity shape) — the host sets say WHO may excuse,
        // the pins say HOW MUCH each one currently does
        Map<String, Integer> platformHosted = new TreeMap<>();
        for (String r : rows) {
            platformHosted.merge(
                    hostOf(r.substring(0, r.indexOf('\t'))), 1, Integer::sum);
        }
        Map<String, Integer> extensionHosted = new TreeMap<>();
        for (String id : extensionRows) {
            extensionHosted.merge(hostOf(id), 1, Integer::sum);
        }
        org.junit.jupiter.api.Assertions.assertEquals(
                new TreeMap<>(PLATFORM_HOST_PINS), platformHosted,
                "LITE-refused rows per platform-test host drifted — GROWTH"
                        + " needs review, SHRINKAGE means ratchet the pin"
                        + " down in the same commit");
        org.junit.jupiter.api.Assertions.assertEquals(
                new TreeMap<>(EXTENSION_HOST_PINS), extensionHosted,
                "extension-grammar rows per host drifted — GROWTH needs"
                        + " review, SHRINKAGE means ratchet the pin down"
                        + " in the same commit");
        // a declared host excusing nothing anywhere is a stale pardon
        List<String> staleHosts = new ArrayList<>();
        for (String h : PLATFORM_TEST_HOSTS) {
            if (!platformHosted.containsKey(h)
                    && !extensionHosted.containsKey(h)) {
                staleHosts.add(h + " (platform set)");
            }
        }
        for (String h : EXTENSION_TEST_HOSTS) {
            if (!extensionHosted.containsKey(h)) {
                staleHosts.add(h + " (extension set)");
            }
        }
        org.junit.jupiter.api.Assertions.assertEquals(List.of(),
                staleHosts.stream().sorted().toList(),
                "declared hosts excuse ZERO rows — remove the stale"
                        + " declarations");
    }

    private interface ThrowingRunnable {
        void run() throws Throwable;
    }

    private static boolean accepts(ThrowingRunnable r) {
        try {
            r.run();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
