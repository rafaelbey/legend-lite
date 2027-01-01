// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.equivalence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * PARSER-EQUIVALENCE'S MEASURED RATCHET VALUES (Bazel workplan P2-16, decision D9 (b)): counts tests pinned by
 * hand-copied constants -- the mutant deck's size, the own-corpus elements matching the referee and rejected by it,
 * each by test file since 2026-12-09 -- measured by this
 * program into {@code ratchets.tsv} ({@code key<TAB>value}, sorted, a blank line between values since 2026-12-09). {@code //parser-equivalence:ratchets} runs it,
 * {@code bazel run //parser-equivalence:update_ratchets} writes the committed copy and {@code //:generated} fails when
 * it is stale; a test compares its live value with the committed one ({@link #measured}). Allowances (the per-host
 * and per-file pins) stay hand-owned in Java.
 *
 * <pre>
 *   PeRatchets &lt;output&gt;
 * </pre>
 */
public final class PeRatchets {

    private PeRatchets() {}

    /** The notes, dated, written into the file as comments above the values (AGENTS.md: a pin moves only with one).
     *  Since 2026-12-09 (the user: "We only want justification for bad changes") only a BAD move needs one: a test file's
     *  own-corpus matches down or gone, or its rejections up or new. Its note names the file's simple name and holds the
     *  date, and tools/guards/shrink_only.py (ratchet_moves; CI's shrink-only job) fails a bad move without one. A good
     *  move -- more matches, fewer rejections, the deck -- needs none: THE USER'S STANDING WORD, 2026-11-24 (relayed by
     *  the orchestrator, verbatim: "Int as float agree, parser bumps are always okay"). The single total's moves, 3090
     *  to 3462, each with its dated line until 2026-12-09, are in git (git log -p on ratchets.tsv). */
    static final java.util.List<String> HISTORY = java.util.List.of(
            "own_corpus.matched split by test file (2026-12-09, the contribution-friction fixes; the user, of a loose"
                    + " floor in its place: \"I really don't like the loosening of the guard\"): own_corpus.matched:<file>"
                    + " and own_corpus.rejected:<file>, each exact, one line a file with a blank line between, so two"
                    + " changes to different test files rarely meet; a bad move needs a dated line here naming the file",
            "own_corpus.rejected:src/test/java/com/legend/platform/ComparisonProvenanceTest.java 0 -> 1 (2026-12-10,"
                    + " heavy failures A1's follow-up): its model of functions generic over relations, lite's own grammar"
                    + " (legend-engine refuses a function's type parameters; S112), declared an extension host"
                    + " (OwnDialectCensusTest); the file's other 7 elements still match",
            "the lakehouse's connections' test files' rejections, new on main (2026-12-18, phase 1 of"
                    + " docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md; on claude/deephaven-3-browser since 2026-12-10), each"
                    + " lite's own Kafka connection, which legend-engine refuses (\"Unknown database type 'Kafka'\"), kept"
                    + " on the user's word (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse):"
                    + " KafkaConnectionTest.java 0 -> 1;"
                    + " src/test/java/com/legend/server/PureV1ApiTest.java 0 -> 1 (OwnDialectCensusTest's extension host);"
                    + " src/test/java/com/legend/planner/SourceConnectionsInARuntimeTest.java 0 -> 1 (PR #339's audit:"
                    + " a runtime binding a Kafka connection beside a database; an extension host too)",
            "the lakehouse's test files' rejections, new on main (2026-12-18, phase 1 of"
                    + " docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md; on claude/deephaven-3-browser since 2026-10-29), each"
                    + " lite's own declared grammar that legend-engine refuses, kept on the user's word"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse):"
                    + " DataProductTest.java 0 -> 1 (###DataProduct, register data-product-shape);"
                    + " LakehouseIngestTest.java 0 -> 2,"
                    + " src/test/java/com/legend/planner/DeploymentPlannerTest.java 0 -> 2, DuckDbIngestPlansTest.java"
                    + " 0 -> 1 and IngestTopicsTest.java 0 -> 1 (###Lakehouse ingests, a Deployment, lite's own Kafka,"
                    + " Files and Simulated connections; OwnDialectCensusTest's extension hosts)",
            "own_corpus.rejected:src/test/java/com/legend/integration/TsEwmaFormsTest.java 0 -> 1 (2026-12-11, PR #247, a"
                    + " new test file): its model template, whose connection is a %s the test fills per database, which"
                    + " the reference parser cannot read, as TsDocumentsTest's; its store matches (own_corpus.matched 1)",
            "own_corpus.rejected:src/test/java/com/legend/integration/ErfIntegrationTest.java 0 -> 1 (2026-12-21, PR #107,"
                    + " a new test file): its model template, whose connection's type and test data are each a %s the"
                    + " test fills per database, which the reference parser cannot read, as TsEwmaFormsTest's; it has no"
                    + " other element",
            "own_corpus.rejected:src/test/java/com/legend/sql/dialect/NarrowedStarReadsTest.java 0 -> 3 (2026-12-12, PR"
                    + " #249, a new test file): its model is joined from pieces around each case's column names and"
                    + " connection, so the reference parser reads three fragments, never the model; it has no other"
                    + " element",
            "own_corpus.rejected:src/test/java/com/legend/integration/LetSharingTest.java 0 -> 1 (2026-12-12, PR #250, a new"
                    + " test file): its function generic over relations, lite's own grammar (legend-engine refuses a"
                    + " function's type parameters; S112), as ComparisonProvenanceTest's; its other models match",
            "own_corpus.rejected:src/test/java/com/legend/exec/DataSourceServersTest.java 1 -> 2 (2026-12-13, PR #275, the"
                    + " serving path's step 4, its audit's should-fix 2; landed 2026-12-15 by PR #298, the serving path's"
                    + " layer 1): its MariaDB cursor test's model template, whose connection is a %s the test fills from"
                    + " the embedded server, which the reference parser cannot read, as the same file's ClickHouse model"
                    + " already is",
            "own_corpus.rejected:src/test/java/com/legend/exec/ServerPoolPostgresTest.java 0 -> 1 (2026-12-13, PR #276,"
                    + " the serving path's step 6, the pool rebuilt; landed 2026-12-15 by the serving path's layer 4):"
                    + " lite's own query run on Postgres's backend with"
                    + " PostgresArmTest's model template, whose connection is a %s the test fills from the backend, which"
                    + " the reference parser cannot read; the corpus counts the one template under the first file that"
                    + " has it, so PostgresArmTest's count falls 3 -> 2 and the total does not move",
            "own_corpus.rejected:src/test/java/com/legend/exec/TimestampUnitDuckDbTest.java 0 -> 1 (2026-12-15, PR #315,"
                    + " the serving path's phase 5, a new test file): its model template, whose connection is a %s the"
                    + " test fills from its backend, which the reference parser cannot read, as TsEwmaFormsTest's; it has"
                    + " no other element",
            "own_corpus.rejected:src/test/java/com/legend/compiler/ExpansionOnDemandTest.java 0 -> 1 (2026-12-16, PR #323,"
                    + " the normalizer on demand, a new test file): its model template, whose connection's type is a %s"
                    + " the test fills with the platform's database, which the reference parser cannot read, as"
                    + " TsEwmaFormsTest's; it has no other element",
            "own_corpus.rejected:src/test/java/com/legend/normalizer/MappingRecordTest.java 0 -> 1 (2026-12-16, PR #323,"
                    + " the normalizer on demand, a new test file): its model template, whose property mapping and"
                    + " association join are %s the test fills per case, which the reference parser cannot read; its"
                    + " other 6 models match (own_corpus.matched 6)",
            "own_corpus.rejected:src/test/java/com/legend/compiler/element/JoinShapeTest.java 0 -> 1 (2026-12-17, PR"
                    + " #323, the audit's M1, a new test file): its database template, whose join is a %s the test fills"
                    + " per case, which the reference parser cannot read; it has no other element",
            "own_corpus.rejected:src/test/java/com/legend/normalizer/MappingRecordTest.java 1 -> 2 (2026-12-17, PR #323,"
                    + " the second audit's M1(b)): a second model template, whose set's body is a %s the test fills per"
                    + " case, which the reference parser cannot read; the file's new view model matches"
                    + " (own_corpus.matched 6 -> 9)",
            "own_corpus.rejected:src/test/java/com/legend/integration/MappingFidelityIntegrationTest.java 0 -> 1"
                    + " (2026-12-17, PR #333, the normalizer on demand's step 2 fidelity, a new test file): its model of"
                    + " user-declared primitives (`Primitive w::ExtInt extends Integer`), legend-pure's grammar, which"
                    + " legend-engine's model grammar lacks (OwnCorpusConformanceTest's PURE-DIALECT-primitive, the host"
                    + " declared in OwnDialectCensusTest); its other elements match (own_corpus.matched 5)",
            "the Deephaven connection's test files' rejections, new on main (2026-12-18, phase 2 of"
                    + " docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit; on claude/deephaven-3-browser since"
                    + " 2026-10-22), each lite's own Deephaven connection with its PreSharedKey, which legend-engine"
                    + " refuses (\"Unknown database type 'Deephaven'\"), kept on the user's word"
                    + " (docs/OWN_CORPUS_DECISIONS.md §15 LITE-DESIGN-deephaven-backend):"
                    + " DeephavenConnectionTest.java 0 -> 1;"
                    + " src/test/java/com/legend/server/PureV1ApiTest.java 1 -> 2 (OwnDialectCensusTest's extension host)",
            "own_corpus.rejected:src/test/java/com/legend/integration/StressOnDeephaven.java 0 -> 1, a new file on main"
                    + " (2026-12-18, phase 2 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its unit 5: the stress corpus"
                    + " on a real Deephaven server; on claude/deephaven-3-browser since 2026-10-25): the runtime it"
                    + " plans the corpus's services on, lite's own Deephaven connection with its PreSharedKey, which"
                    + " legend-engine refuses (\"Unknown database type 'Deephaven'\"), kept on the user's word"
                    + " (docs/OWN_CORPUS_DECISIONS.md §15 LITE-DESIGN-deephaven-backend); it has no other element",
            "the Deephaven server's deployment tests' rejections (2026-12-18, phase 4 of"
                    + " docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit, PR #356: a deployment's plan for a"
                    + " Deephaven server; on claude/deephaven-3-browser since 2026-11-15), each lite's own declared"
                    + " grammar that legend-engine refuses, kept on the user's word (docs/OWN_CORPUS_DECISIONS.md §15"
                    + " LITE-DESIGN-deephaven-backend, §16 LITE-DESIGN-lakehouse):"
                    + " src/test/java/com/legend/planner/DeploymentPlannerTest.java 2 -> 3 (its server's models: a"
                    + " Deephaven connection, §15, a Deployment to it and lite's own Files connection, §16);"
                    + " src/test/java/com/legend/planner/BoundaryRequestsAreClosedTest.java 0 -> 1 (the deephaven door's"
                    + " model: a Deployment, lite's own Kafka connection, §16, and a Deephaven connection, §15)",
            "own_corpus.rejected:src/test/java/com/legend/planner/KeptBaseTest.java 0 -> 1, a new test file (2026-12-19,"
                    + " phase 5 of docs/DEEPHAVEN_LANDING_PLAN_2026_12_17.md, its first unit: the kept base's guard, a"
                    + " grid's base planned as a step of its own): its model, lite's own Deephaven connection with its"
                    + " PreSharedKey, which legend-engine refuses (\"Unknown database type 'Deephaven'\"), kept on the"
                    + " user's word (docs/OWN_CORPUS_DECISIONS.md §15 LITE-DESIGN-deephaven-backend), declared an"
                    + " extension host (OwnDialectCensusTest); it has no other element",
            "own_corpus.rejected:src/test/java/com/legend/testdatagen/TestDataPlannerTest.java 2 -> 4 (2026-12-20,"
                    + " legend-engine's checks on its edition: an element's path used twice is refused, so the test's"
                    + " connection, which shared t::C with a class, is t::Conn): two of its models the corpus skipped"
                    + " for the shared path are read now, and their connection, a %s the test fills per database, the"
                    + " reference parser cannot read, as TsEwmaFormsTest's",
            "own_corpus.matched:src/test/java/com/legend/integration/EmbeddedDataKindsTest.java 10 -> 9 (2026-12-20,"
                    + " legend-engine's checks on its edition: a data element whose data is a reference to another,"
                    + " which legend-engine refuses (\"Cannot use Data element reference in a Data element\"), left the"
                    + " test's model)",
            "own_corpus.rejected:src/test/java/com/legend/normalizer/ConstraintMessageByEditionTest.java 0 -> 1"
                    + " (2026-12-20, PR #407's first audit, S1: the constraint message's refusal at query): the new"
                    + " text block is no model of its own but the head of a class with its constraint, ending at the"
                    + " class's brace, which the test splices into MappingCheckedAsPureTest's model; the reference"
                    + " parser reads no fragment",
            "own_corpus.rejected:src/test/java/com/legend/ReferenceIntegrityTest.java 2 -> 3 (2026-12-20, PR #413, a"
                    + " mapping's include of a data space): the data space cases' shared head, a fragment whose data"
                    + " space's body each case appends, which the reference parser cannot read; the cases themselves"
                    + " match (its matched 69 -> 74)",
            "own_corpus.rejected:src/test/java/com/legend/integration/IncludeDataSpaceTest.java 0 -> 3, a new test file"
                    + " (2026-12-20, PR #413, a mapping's include of a data space): two templates, the runtime whose"
                    + " mapping and the mapping whose include are a %s the test fills per case, which the reference"
                    + " parser cannot read, and its data product, lite's own grammar (register row data-product-shape),"
                    + " for which legend-engine has no section parser; its other 14 elements match",
            "own_corpus.rejected:src/test/java/com/legend/integration/IncludeDataSpaceTest.java 3 -> 4 (2026-12-21,"
                    + " PR #413's second review): its function-form mapping over a library, lite's own grammar"
                    + " (LITE-DESIGN-mapping-as-function), declared an extension host (OwnDialectCensusTest); its"
                    + " matched 14 -> 15",
            "own_corpus.rejected:src/test/java/com/legend/integration/IncludeDataSpaceTest.java 4 -> 5 (2026-12-21,"
                    + " PR #416, the user's \"2 yes fix\"): a function-form mapping under the name of a library's"
                    + " mapping, refused as \"Duplicated element\", lite's own grammar"
                    + " (LITE-DESIGN-mapping-as-function), which the reference parser cannot read; its other new models"
                    + " match (its matched 15 -> 17)",
            "own_corpus.rejected:src/test/java/com/legend/normalizer/IncludeRulesTest.java 0 -> 1 (2026-12-21, PR #416,"
                    + " the user's \"2 yes fix\"): a function-form mapping defined twice, beside a DSL mapping of its"
                    + " name and under a class's name, each refused as \"Duplicated element\", lite's own grammar"
                    + " (LITE-DESIGN-mapping-as-function), declared an extension host (OwnDialectCensusTest); its other"
                    + " new models match (its matched 36 -> 40)",
            "own_corpus.rejected:src/test/java/com/legend/testdatagen/TestDataPlannerTest.java 2 -> 4 (2026-12-22,"
                    + " PR #424, PARK-25's element kinds): its connection took a name of its own (t::C -> t::Conn), as a"
                    + " connection named like the model's class is a duplicated element now; two string pieces of its"
                    + " connection, rejected alone as they were in TimestampUnitDuckDbTest.java whose identical text"
                    + " held them, are this file's own snippets now: no parser changed",
            "own_corpus.rejected:src/test/java/com/legend/parser/DataProductAccessorTest.java 0 -> 1, a new test file"
                    + " (2026-12-20, the first pull request of docs/designs/2026-12-18-querying-data-products.md: a"
                    + " data product's access point read as a relation, #P{product.accessPoint}#): its model template,"
                    + " whose empty connection is a %s the test fills from its backend and which declares a"
                    + " ###DataProduct with access points reading #P{...}#, which the reference parser cannot read"
                    + " (legend-engine 4.145.0 has no data product grammar and no P accessor; register:"
                    + " data-product-shape); it has no other element",
            "own_corpus.rejected:src/test/java/com/legend/parser/IngestAccessorTest.java 0 -> 1, a new test file"
                    + " (2026-12-22, step 1 of docs/designs/2026-12-22-lakehouse-end-to-end.md, signed by the user that"
                    + " day): its one model, two ###Lakehouse ingests whose datasets it reads by name, lite's own"
                    + " declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse; OwnDialectCensusTest's extension host)",
            "a query on a deployment's rejections (2026-12-22, PR #430, step 1 of"
                    + " docs/designs/2026-12-22-lakehouse-end-to-end.md, signed by the user that day), each a model"
                    + " with a Deployment, lite's own declared grammar, which legend-engine refuses"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse):"
                    + " src/test/java/com/legend/planner/DeploymentPlannerTest.java 3 -> 5 (two more deployments, and"
                    + " access points over the tables each loads or does not; and a deployment on a connection that maps"
                    + " its tables);"
                    + " src/test/java/com/legend/planner/DuckDbIngestPlansTest.java 1 -> 2 (its stores with a"
                    + " deployment and an access point, read where the ingest landed)",
            "own_corpus.rejected:src/test/java/com/legend/integration/PricingTablesTest.java 0 -> 1 (2026-12-22, PR #436, a"
                    + " new test file): its connection and runtime, whose database type and seeded rows are %s the test"
                    + " fills per database, which the reference parser cannot read, as TsDocumentsTest's; the model it"
                    + " compiles is the projects' own files, and it has no other element",
            "own_corpus.rejected:src/test/java/com/legend/integration/PricingValuesTest.java 0 -> 1 (2026-12-22, PR #449, a"
                    + " new test file): its connections and runtimes, whose database type and seeded rows are %s the test"
                    + " fills per database, as PricingTablesTest's; the model it compiles is the projects' own files, and it"
                    + " has no other element",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryLoads.java 0 -> 1, a new test file (2026-12-22, step"
                    + " 2 of docs/designs/2026-12-22-lakehouse-end-to-end.md, signed by the user that day): its one model"
                    + " template, whose ingest, datasets and database are each a %s a test fills, which the reference"
                    + " parser cannot read; it lands a ###Lakehouse ingest on a Deployment's history target, lite's own"
                    + " declared grammar (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistorySnapshots.java 0 -> 1, a new test file (2026-12-22, the"
                    + " snapshots of step 2 of docs/designs/2026-12-22-lakehouse-end-to-end.md, signed by the user that"
                    + " day): the class, the mapping and the runtime a test reads its history by, over a database that"
                    + " includes the ingest of HistoryLoads's template, its connection a %s the test fills; lite's own"
                    + " declared grammar (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/DeploymentPlannerTest.java 5 -> 6 (2026-12-24, PR #561, a"
                    + " count by an append-only dataset's key on any connection to a history target's database): the"
                    + " text of a second connection to that database, a piece of a string the test ends with each"
                    + " case's own settings, which no parser reads alone; the runtime the test reads by is counted with"
                    + " the matched",
            "own_corpus.rejected:src/test/java/com/legend/planner/AutoTriggerTest.java 0 -> 1, a new test file (2026-12-25,"
                    + " the trigger, step 3 of docs/designs/2026-12-24-materialized-views-and-availability.md, signed by"
                    + " the user 2026-12-24): its one model, a template whose ingests of views and whose deployment's list"
                    + " are each a %s a test fills; lite's own declared grammar (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/server/CommandRunTest.java 0 -> 1, a new test file (2026-12-25,"
                    + " the same step): its one model, a template whose view's function, further ingests and database file"
                    + " are each a %s the test fills; the same declared grammar",
            "own_corpus.rejected:src/test/java/com/legend/planner/AutoTriggerTest.java 1 -> 2 (2026-12-25, a"
                    + " batch's document, step 4 of docs/designs/2026-12-24-materialized-views-and-availability.md, signed"
                    + " by the user 2026-12-25): a second model, a template as the first, whose ingests name the class of"
                    + " what a batch says of itself; lite's own declared grammar (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/parser/LakehouseIngestTest.java 2 -> 3 (2026-12-25,"
                    + " the same step): a model whose ingest names that class by its bare name, the name a %s the test"
                    + " fills; the same declared grammar",
            "own_corpus.rejected:src/test/java/com/legend/server/LoadCommandTest.java 0 -> 2, a new test file (2026-12-22,"
                    + " the load command, step 2 of docs/designs/2026-12-22-lakehouse-end-to-end.md, signed by the user"
                    + " that day): its model's two files, a ###Lakehouse ingest and the Deployments that land it, lite's"
                    + " own declared grammar (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/server/SnowflakeTokenTest.java 0 -> 1, a new test file (2026-12-26,"
                    + " step 6 of docs/designs/2026-12-26-query-from-anywhere.md, signed by the user that day): its one model"
                    + " holds ###Lakehouse ingests and the Deployment that lands them, lite's own declared grammar, which"
                    + " legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/server/KerberosDataCubePostgresTest.java 0 -> 1, a new test file"
                    + " (2026-12-26, step 3 of docs/designs/2026-12-26-query-from-anywhere.md, signed by the user that"
                    + " day): its model, a ###Lakehouse ingest and the Deployment that lands it on Postgres, lite's own"
                    + " declared grammar (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/CompilerModuleTest.java 0 -> 1 (2026-12-22, the load command,"
                    + " whose model is several files): a class no parser reads, for the test that its refusal names the"
                    + " file it is in",
            "own_corpus.rejected:src/test/java/com/legend/rcorpus/SemiStructuredTests.java 0 -> 1, a new test file"
                    + " (2026-12-24, step 6 of docs/designs/2026-12-23-parity-program.md, signed by the user 2026-12-23): it"
                    + " writes each of legend-engine's semi-structured tests as a Pure function round the test's own names"
                    + " and data, so the pieces in its text are no program alone; the parser reads each whole when it runs",
            "own_corpus.rejected:src/test/java/com/legend/parser/PureMappingEndTest.java 0 -> 1, a new test file"
                    + " (2026-12-24, the parity program's Pure tests): its one model, whose class mapping's lines are a %s"
                    + " the test fills, with the spellings legend-engine's grammar refuses among them",
            "own_corpus.matched:src/test/java/com/legend/integration/LegendLiteGapTest.java 28 -> 24 (2026-12-24, the"
                    + " parity program's climb): the test of one gap is deleted with the gap, a model-to-model"
                    + " property through an enumeration mapping (its one enumeration, two classes and mapping);"
                    + " ModelToModelEnumerationTest, a new file, holds its answers",
            "own_corpus.rejected:src/test/java/com/legend/exec/DeployedAccessPoints.java 0 -> 1, a new test file (2026-12-24,"
                    + " step 3 of docs/designs/2026-12-22-lakehouse-end-to-end.md, access points deployed as views:"
                    + " docs/designs/2026-12-23-access-points-as-views.md, signed by the user that day): its one model"
                    + " template, whose package, access points and database are each a %s a test fills, which the"
                    + " reference parser cannot read; a ###Lakehouse ingest, a Deployment and a ###DataProduct, lite's own"
                    + " declared grammar (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/AccessPointPlannerTest.java 0 -> 1, a new test file"
                    + " (2026-12-24, the same step and design): its one model template, whose deployment, access points and"
                    + " history connection are each a %s a test fills; the same grammar of lite's own",
            "own_corpus.rejected:src/test/java/com/legend/javaclasses/GeneratedClassesRunTest.java 0 -> 1 (2026-12-24,"
                    + " PR #482, the Java class generator): its model of what the generator refuses holds a class with a"
                    + " property typed Relation<(x:Integer)>, which the reference parser refuses and lite reads; the"
                    + " generator's refusal of that property by name is what the test asserts. The file's other 2"
                    + " elements match",
            "own_corpus.matched:src/test/java/com/legend/normalizer/MappingNormalizerTest.java 392 -> 389 (2026-12-24, a"
                    + " runtime's JSON read from the runtime): the test of the deleted step, which wrote the JSON into"
                    + " the mapping, is deleted with its model",
            "own_corpus.rejected:src/test/java/com/legend/javaclasses/TrickyModelsTest.java 0 -> 1 (2026-12-24, PR"
                    + " #482, the Java class generator's review fixes): its model of defaults is a text whose two"
                    + " negative defaults (= -1, = -2.5) the test fills into a %s, so the piece alone is no program."
                    + " legend-pure's grammar reads a negative number as a default (M3CoreParser.g4, instanceLiteral)"
                    + " and lite follows it; legend-engine's refuses one (run on the engine runner: Unexpected"
                    + " token). The generator writing each as a Java literal is what the test asserts. The file's"
                    + " other elements match",
            "own_corpus.rejected:src/test/java/com/legend/rcorpus/MappingFeatureTests.java 0 -> 1, a new test file"
                    + " (2026-12-24, step 5 of docs/designs/2026-12-23-parity-program.md, signed by the user 2026-12-23): it"
                    + " writes legend-engine's mapping feature tests as SemiStructuredTests writes the others; one piece is"
                    + " in both files, and the sweep counts it in the first",
            "own_corpus.rejected:src/test/java/com/legend/planner/DeploymentPlannerTest.java 6 -> 9 (2026-12-25, step 4"
                    + " (f) of docs/designs/2026-12-24-materialized-views-and-availability.md, signed by the user"
                    + " 2026-12-24): its model of the materialized views a Deephaven server's plan makes, its three"
                    + " sections each lite's own declared grammar (###Lakehouse ingests and a Deployment, a database"
                    + " that includes them, a runtime over it), which legend-engine refuses"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/DuckDbIngestPlansTest.java 2 -> 3 (2026-12-25, step 4"
                    + " (e) of docs/designs/2026-12-24-materialized-views-and-availability.md, signed by the user"
                    + " 2026-12-24): its model of materialized views deployed on a live target, ###Lakehouse ingests"
                    + " and a Deployment, lite's own declared grammar, which legend-engine refuses"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/parser/MaterializedViewTest.java 0 -> 1, a new test file"
                    + " (2026-12-24, the first pull request of step 2 of"
                    + " docs/designs/2026-12-24-materialized-views-and-availability.md, signed by the user that day): its"
                    + " stores, a database that includes the ###Lakehouse ingests its views are in and read, lite's own"
                    + " declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse; OwnDialectCensusTest's extension host)",
            "own_corpus.rejected:src/test/java/com/legend/integration/TableIsOneValueTest.java 0 -> 1 (2026-12-24, PR"
                    + " #525's review): its one generic function, nd::pick<T>, a piece of its own beside the model."
                    + " legend-pure declares its own functions with type parameters (first<T>, head<T>) and lite reads"
                    + " them; legend-engine's grammar reads none on a function, so the reference parser refuses the"
                    + " piece. A table's first() written in such a function is what the test asserts. The file's"
                    + " other elements match",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryBusinessDates.java 5 -> 7 (2026-12-26, step 5 of"
                    + " docs/designs/2026-12-26-bitemporal-milestoning.md, signed by the user that day): the classes asked over"
                    + " a materialized view and over what it reads, a mapping written once for the two with its name left open,"
                    + " and a store that includes ###Lakehouse ingests, lite's own declared grammar, which the reference parser"
                    + " refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryBusinessDates.java 0 -> 5, a new test file (2026-12-26,"
                    + " step 2 of docs/designs/2026-12-26-bitemporal-milestoning.md, signed by the user that day): its models of"
                    + " an ingest that keeps business dates and of classes over it are put together from pieces, each a part"
                    + " of an element or lite's own declared ###Lakehouse grammar, so none is a program the reference parser"
                    + " reads alone (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryBusinessDates.java 7 -> 8 (2026-12-26, asOf(%latest) in"
                    + " docs/designs/2026-12-26-bitemporal-milestoning.md, amended that day): a dataset's read at a day it is"
                    + " given, the piece a function and an access point of the test are put together from, which reads an"
                    + " ingest's dataset (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryDesk.java 0 -> 1, a new test file (2026-12-26, the harder"
                    + " trials of docs/designs/2026-12-22-lakehouse-end-to-end.md kept as tests): its model of a desk's classes,"
                    + " whose store includes ###Lakehouse ingests, lite's own declared grammar, each table's schema a mark the"
                    + " test fills (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse); its other element, a class,"
                    + " matches",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryDates.java 0 -> 10, a new test file (2026-12-26, step 1"
                    + " of docs/designs/2026-12-26-bitemporal-milestoning.md, signed by the user that day): its model of"
                    + " classes over what an ingest landed is put together from pieces, each a part of an element or lite's"
                    + " own declared ###Lakehouse grammar (#I{...}#, include Ingest), so none is a program the reference"
                    + " parser reads alone (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/DatedClassTest.java 0 -> 1, a new test file (2026-12-26,"
                    + " the same step): its one model holds ###Lakehouse ingests and Deployments, lite's own declared"
                    + " grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/DeploymentCasesDuckDbTest.java 0 -> 1 (2026-12-26, step 10"
                    + " of docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, signed by the user 2026-12-25): its"
                    + " model of a materialized view that reads a file, a ###Lakehouse ingest and a Deployment, lite's own"
                    + " declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/DeployedAccessPointsSnowflakeTest.java 0 -> 1 (2026-12-26,"
                    + " step 1 of docs/designs/2026-12-26-query-from-anywhere.md, signed by the user that day): its model of"
                    + " classes over the tables a test loads on the account, plain Legend, whose package, schema and"
                    + " connection are each a %s the test fills, which the reference parser cannot read",
            "own_corpus.rejected:src/test/java/com/legend/server/CheckCommandTest.java 0 -> 1 (2026-12-27, step (c) of"
                    + " docs/designs/2026-12-24-data-quality-rules.md, a rule on a class): the function its class is"
                    + " mapped over, which reads an ingest's dataset (#I{...}#), lite's own declared grammar, which"
                    + " legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse); its class, mapping"
                    + " and rules match (own_corpus.matched 6 -> 10)",
            "own_corpus.rejected:src/test/java/com/legend/planner/OnlyLoadedTablesTest.java 0 -> 1, a new test file"
                    + " (2026-12-27, step 1 of docs/designs/2026-12-26-any-query-as-a-view-or-a-product.md, signed by the user"
                    + " 2026-12-26): its one model holds ###Lakehouse ingests, a view, data products over their tables and"
                    + " Deployments, lite's own declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/HistoryPlannerTest.java 0 -> 1 (2026-12-28, step 2 of"
                    + " docs/designs/2026-12-27-iceberg-tables.md, signed by the user that day): its connection to a catalog"
                    + " of Iceberg tables, lite's own declared words, which legend-engine refuses"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/exec/Polaris.java 0 -> 1, a new test file"
                    + " (2026-12-28, the same step): the start of a connection to the catalog a test makes, put together"
                    + " from pieces, so no program the reference parser reads alone; the same declared words",
            "own_corpus.rejected:src/test/java/com/legend/server/LoadIntoACatalogDuckDbTest.java 0 -> 1, a new test file"
                    + " (2026-12-28, the same step): its one model, a ###Lakehouse ingest and the Deployment that lands it in"
                    + " a catalog, lite's own declared grammar, which legend-engine refuses",
            "own_corpus.matched:src/test/java/com/legend/compiler/spec/BodyScanTest.java 10 -> 0 (2026-12-28, the"
                    + " mapping compile's items 2.2 to 2.7): the test is renamed BodyNoteTest, after what it asks now, and its"
                    + " 10 are on that file's row",
            "own_corpus.rejected:src/test/java/com/legend/planner/DatedClassTest.java 1 -> 2 (2026-12-29,"
                    + " docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md): its model of classes over"
                    + " a data product, whose ###Lakehouse ingests, Deployment and ###DataProduct are lite's own"
                    + " declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse), and whose access point's function is a %s the test fills",
            "own_corpus.rejected:src/test/java/com/legend/compiler/spec/DeployedProductByEditionTest.java and"
                    + " DeployedViewByEditionTest.java 0 -> 1 each, two new test files (2026-12-29,"
                    + " docs/designs/2026-12-28-who-makes-and-who-loads.md): the one model of each, whose ###Lakehouse"
                    + " ingests, Deployment and ###DataProduct are lite's own declared grammar, which legend-engine refuses"
                    + " (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse), its parts each a %s the test fills",
            "own_corpus.rejected:src/test/java/com/legend/exec/HistoryViews.java 0 -> 1 (2026-12-29, the same page): its"
                    + " model of a class over a view that gained a column, whose store includes ###Lakehouse ingests, lite's"
                    + " own declared grammar, and whose function's body is a %s the test fills",
            "own_corpus.rejected:src/test/java/com/legend/planner/NeededRightsTest.java 0 -> 1,"
                    + " src/test/java/com/legend/server/RightsCommandTest.java 0 -> 1 and"
                    + " src/test/java/com/legend/exec/AccountRightsPostgresTest.java 0 -> 1, three new test files (2026-12-30,"
                    + " point 6 of docs/designs/2026-12-28-who-makes-and-who-loads.md, signed by the user on 2026-12-28, the"
                    + " rights that each account of a deployment needs): each its one model, ###Lakehouse ingests and"
                    + " Deployments, lite's own declared grammar, which legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16"
                    + " LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/AnotherTeamsProductTest.java 0 -> 1, a new test file"
                    + " (2026-12-31, docs/designs/2026-12-29-teams-use-each-others-models.md): its one model, two teams'"
                    + " ###Lakehouse ingests, Deployments and ###DataProducts, lite's own declared grammar, which"
                    + " legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse)",
            "own_corpus.rejected:src/test/java/com/legend/planner/AskedThroughADataSpaceTest.java 0 -> 1, a new test"
                    + " file (2026-12-30, the same page, build order 4): its one model, a team's ingest, Deployment,"
                    + " ###DataProduct and the data space that names it, lite's own declared grammar, which"
                    + " legend-engine refuses (docs/OWN_CORPUS_DECISIONS.md §16 LITE-DESIGN-lakehouse); and"
                    + " own_corpus.matched of it 0 -> 1, a second connection, which both read alike",
            "own_corpus.rejected:src/test/java/com/legend/exec/DeployedAccessPoints.java 1 -> 2 (2026-12-31, the same"
                    + " page: a product read beside each row of a class): its second model, a class, its mapping and"
                    + " two functions that read a data product's access points, #P{...}#, an accessor that none of the"
                    + " pinned legend-engine's grammars reads (register data-product-shape)");

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: PeRatchets <output>");
        }
        Map<String, Integer> out = new TreeMap<>();
        out.put("mutation.deck", MutationFuzzTest.deckSize());
        out.putAll(OwnCorpusLedgerDraft.diffs().byFile());
        StringBuilder text = new StringBuilder("# parser-equivalence's measured ratchet values (PeRatchets) --"
                + " regenerate: bazel run //parser-equivalence:update_ratchets\n");
        HISTORY.forEach(h -> text.append("# ").append(h).append('\n'));
        // a blank line between values (2026-12-09): git merges two changes to neighbouring lines only when an unchanged
        // line stands between them, and two changes to neighbouring test files' counts are the common pair
        String sep = "";
        for (Map.Entry<String, Integer> e : out.entrySet()) {
            text.append(sep).append(e.getKey()).append('\t').append(e.getValue()).append('\n');
            sep = "\n";
        }
        Files.writeString(Path.of(args[0]), text.toString(), StandardCharsets.UTF_8);
    }

    /** The committed file, read on first use only: the generator ({@link #main}) never reads it, so a damaged copy
     *  cannot block its own regeneration. */
    private static final class Committed {
        static final Map<String, Integer> VALUES = load();

        private static Map<String, Integer> load() {
            Map<String, Integer> m = new TreeMap<>();
            try (InputStream in = PeRatchets.class.getResourceAsStream("ratchets.tsv")) {
                if (in == null) {
                    throw new IllegalStateException("ratchets.tsv is not on the classpath -- bazel run //parser-equivalence:update_ratchets");
                }
                int n = 0;
                for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    n++;
                    if (line.isBlank() || line.startsWith("#")) {
                        continue;
                    }
                    String[] kv = line.split("\t", -1);
                    if (kv.length != 2 || !kv[1].matches("-?\\d+")) {
                        throw new IllegalStateException("ratchets.tsv line " + n + " is no key<TAB>integer: " + line
                                + " -- bazel run //parser-equivalence:update_ratchets");
                    }
                    m.put(kv[0], Integer.parseInt(kv[1]));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return m;
        }
    }

    /** The committed values whose keys start with {@code prefix}, sorted. */
    static Map<String, Integer> measuredUnder(String prefix) {
        Map<String, Integer> out = new TreeMap<>();
        Committed.VALUES.forEach((k, v) -> {
            if (k.startsWith(prefix)) {
                out.put(k, v);
            }
        });
        return out;
    }

    /** The committed measured value for {@code key}. */
    static int measured(String key) {
        Integer v = Committed.VALUES.get(key);
        if (v == null) {
            throw new IllegalStateException("ratchets.tsv has no " + key
                    + " -- bazel run //parser-equivalence:update_ratchets");
        }
        return v;
    }
}
