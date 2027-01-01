// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import com.legend.database.Databases;
import com.legend.executionplan.ExecutionPlan.Column;
import com.legend.executionplan.ExecutionPlan.Database;
import com.legend.executionplan.ExecutionPlan.Multiplicity;
import com.legend.executionplan.ExecutionPlan.Parameter;
import com.legend.executionplan.ExecutionPlan.Sequence;
import com.legend.executionplan.ExecutionPlan.LoadStep;
import com.legend.executionplan.ExecutionPlan.Slot;
import com.legend.executionplan.ExecutionPlan.Sql;
import com.legend.executionplan.ExecutionPlan.Target;
import com.legend.executionplan.ExecutionPlan.TdsResult;
import com.legend.model.AuthenticationSpec;
import com.legend.model.ConnectionDefinition;
import com.legend.model.ConnectionSpecification;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The lite plan format reads back what it writes: every node kind (every connection specification and authentication:
 *  the model's codec, {@code model.ConnectionWireTest}, since the dialect program's Phase 6, 2026-10-16). */
class PlanJsonTest {

    private static Target target(ConnectionSpecification spec, AuthenticationSpec auth) {
        return com.legend.planner.LoadPlanner.withLoads(new Target(new Database.Declared(com.legend.planner.ConnectionPlans.of(new ConnectionDefinition("store::Conn", "store::DB", Databases.PLATFORM,
                spec, auth)), null), List.of(), List.of(), null, null, null),
                List.of(new LoadStep.Statement("create table T(ID INT)")));
    }

    /** A project's refusal is its record, {code, values}, written in a fixed order and read back; a malformed one is
     *  refused by name (the BE audit 4's SHOULD, 2026-11-21: until then a sentence, then a record no test round-tripped). */
    @Test
    void aProjectsRefusalIsItsRecord_writtenInOrder_readBack_aMalformedOneRefusedByName() {
        com.legend.error.ErrorRecord refused = com.legend.error.ErrorRecord.of(
                com.legend.error.CompileKind.DATA_TABLE_UNDECLARED, List.of("proj::PartyData", "PARTY.NOPE"));
        Target t = new Target(new Database.Declared(com.legend.planner.ConnectionPlans.of(new ConnectionDefinition(
                "store::Conn", "store::DB", Databases.PLATFORM, new ConnectionSpecification.InMemory(),
                new AuthenticationSpec.TestAuth())), new ExecutionPlan.Project("k", refused)), List.of(), List.of(),
                null, null, null);
        String json = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null))));
        // the code qualified, as the test plan spells a record's (the BE audit 5's L6, 2026-11-21)
        assertTrue(json.contains("\"refused\":{\"code\":\"compile.DATA_TABLE_UNDECLARED\",\"values\":[\"proj::PartyData\","
                + "\"PARTY.NOPE\"]}"), json);
        assertEquals(json, PlanJson.write(PlanJson.read(json)));
        assertEquals("the Data element proj::PartyData fills PARTY.NOPE, which no Database of the model declares",
                ((Database.Declared) ((Sql) ((TdsResult) PlanJson.read(json).root()).sql()).target().database())
                        .project().refused().sentence());
        // a sentence, an unknown or bare or other code, a value not a text, too few values: each by name (more values
        // than the sentence prints are facts a record may carry: the BE audit 6's L-2)
        for (String bad : List.of("\"refused\":\"a sentence\"", "\"refused\":{\"code\":\"compile.NO_SUCH\",\"values\":[]}",
                "\"refused\":{\"code\":\"DATA_TABLE_UNDECLARED\",\"values\":[\"a\",\"b\"]}",
                "\"refused\":{\"code\":\"compile.MISSING_STORE\",\"values\":[\"a\"]}",
                "\"refused\":{\"code\":\"run.DIVIDE_BY_ZERO\",\"values\":[\"a\"]}",
                "\"refused\":{\"code\":\"compile.DATA_TABLE_UNDECLARED\",\"values\":[1]}",
                "\"refused\":{\"code\":\"compile.DATA_TABLE_UNDECLARED\",\"values\":[\"one\"]}")) {
            String broken = json.replaceFirst("\"refused\":\\{[^}]*\\}", java.util.regex.Matcher.quoteReplacement(bad));
            assertTrue(!broken.equals(json), bad);
            assertThrows(IllegalArgumentException.class, () -> PlanJson.read(broken), bad);
        }
    }

    @Test
    void everyNodeKindAndParameterReadsBack() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        ExecutionPlan plan = ExecutionPlan.reading(
                List.of(new Parameter("name", "String", new Multiplicity(1, 1), List.of()),
                        new Parameter("ids", "Integer", new Multiplicity(0, null), List.of()),
                        new Parameter("status", "model::Status", new Multiplicity(1, 1), List.of("ACTIVE", "CLOSED"))),
                new Sequence(List.of(
                        new TdsResult(TdsResult.Shape.RELATION, List.of(new Column("name", "String", new Multiplicity(1, 1), "VARCHAR", new com.legend.sql.SqlDdl.ColumnType.Sized("VARCHAR", 100), null)),
                                new Sql("select NAME as \"name\" from T where NAME = ? and ID = ANY(?)",
                                        List.of(new Slot("name", new ExecutionPlan.Binding.One("VARCHAR", null)),
                                                new Slot("ids", new ExecutionPlan.Binding.Array("INTEGER", null))), t, null)),
                        // a placeholder of a declared kind (H2): its fixed type in the text, bound bare (P4)
                        new TdsResult(TdsResult.Shape.RELATION, List.of(new Column("x", "Float", new Multiplicity(1, 1), "DOUBLE", null, null)),
                                new Sql("select ID * CAST(? AS FLOAT) as x from T", List.of(new Slot("f",
                                        new ExecutionPlan.Binding.One("DECIMAL", null))), t, null)),
                        // a date-time bound as its text, every digit (a finer one than the slot keeps raised by its
                        // statement, S181, A7)
                        // (its written-precision fact too, format 17: the column's fourth fact round-trips; a value
                        // root's instant is MINIMAL, format 18)
                        new TdsResult(TdsResult.Shape.VALUE, List.of(new Column("t", "DateTime", new Multiplicity(0, 1), "TIMESTAMP", null,
                                ExecutionPlan.Precision.MINIMAL)),
                                new Sql("select CAST(? AS TIMESTAMP) as t", List.of(new Slot("t",
                                        new ExecutionPlan.Binding.One("TIMESTAMP", new ExecutionPlan.AsText()))), t,
                                        null)),
                        new TdsResult(TdsResult.Shape.OBJECTS, List.of(new Column("value", "model::Person", new Multiplicity(0, null), "VARCHAR", null, null)),
                                new Sql("select json_object(...) from T", List.of(), t, null)),
                        // a write plan's steps (the writes design's leg 7): a change whose count a later slot binds,
                        // one whose count none reads, and a check
                        new ExecutionPlan.Update(new Sql("update T set ID = ? where ID > 0", List.of(new Slot("id",
                                new ExecutionPlan.Binding.One("BIGINT", null))), t, null), ExecutionPlan.COUNT),
                        new ExecutionPlan.Update(new Sql("drop table if exists S;", List.of(), t, null), null),
                        new ExecutionPlan.Check(new Sql("select 1 from T", List.of(), t, null)))));
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
    }

    @Test
    void bothLoadStepKindsReadBack_theStatementsBlobInTheBundle() {
        Target t = com.legend.planner.LoadPlanner.withLoads(new Target(new Database.Declared(com.legend.planner.ConnectionPlans.of(new ConnectionDefinition("store::Conn", "store::DB",
                Databases.PLATFORM, new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth())), null),
                List.of("SET TimeZone='UTC'"), List.of(), null, null, null),
                com.legend.setup.LoadSteps.of(List.of(new LoadStep.Statement("create table T(ID INTEGER, NAME VARCHAR)")))
                        .then(com.legend.setup.LoadSteps.blob(List.of("insert into T values (1, 'O''Brien'), (2, NULL)"), "T")));
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 1", List.of(), t, null)));
        ExecutionPlan back = PlanJson.read(PlanJson.write(plan));
        assertEquals(plan, back);
        ExecutionPlan.Load load = ((TdsResult) back.root()).sql().target().loads().get(0);
        LoadStep.Statements blob = (LoadStep.Statements) load.steps().get(1);
        assertEquals(List.of("insert into T values (1, 'O''Brien'), (2, NULL)"),
                DataRef.Statements.decode(load.content().get(blob.ref().digest())));
    }

    /** A statement's bound {@code data:} payload (the JSON pass, 2026-11-11): named by its digest, its text the
     *  statement's content -- the same bundle a load's is: read back whole, and through the bundle inline below the
     *  limit and beside the plan above it, a blob whose bytes are not its digest refused by name; a payload slot whose
     *  digest the content lacks, or content no slot binds, refused at construction. */
    @Test
    void aBoundPayloadIsTheStatementsContentByDigest() {
        Target t = new Target(new Database.Platform(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM), null),
                List.of(), List.of(), null, null, null);
        for (String json : List.of("[{\"t\":\"it's a \\\\ b\\nc\"},1.50,null]",
                "[" + "\"x\",".repeat(PlanJson.INLINE_LIMIT_BYTES / 4) + "\"y\"]")) {
            String digest = com.legend.cache.Hash.ofUtf8(json).hex();
            Sql sql = new Sql("select * from json_each(?)", List.of(new Slot("",
                    new ExecutionPlan.Binding.Payload(digest, json.length()))), t, null,
                    List.of(), null, java.util.Map.of(digest, json));
            ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), sql));
            assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
            PlanJson.Bundle bundle = PlanJson.writeBundle(plan);
            boolean large = json.length() > PlanJson.INLINE_LIMIT_BYTES;
            assertEquals(large ? java.util.Map.of(digest, json) : java.util.Map.of(), bundle.blobs(), "the blobs");
            assertEquals(!large, bundle.json().contains("\"content\""), "inline below the limit only");
            assertEquals(plan, PlanJson.read(bundle.json(), bundle.blobs()));
            if (large) {
                var tampered = assertThrows(IllegalArgumentException.class,
                        () -> PlanJson.read(bundle.json(), java.util.Map.of(digest, json + " ")));
                assertTrue(tampered.getMessage().contains("not their digest"), tampered.getMessage());
                var missing = assertThrows(IllegalArgumentException.class,
                        () -> PlanJson.read(bundle.json(), java.util.Map.of()));
                assertTrue(missing.getMessage().contains("which its content lacks"), missing.getMessage());
            }
        }
        var lacks = assertThrows(IllegalArgumentException.class, () -> new Sql("select ?", List.of(new Slot("",
                new ExecutionPlan.Binding.Payload("0".repeat(64), 0))), t, null, List.of(), null,
                java.util.Map.of()));
        assertTrue(lacks.getMessage().contains("which its content lacks"), lacks.getMessage());
        var unread = assertThrows(IllegalArgumentException.class, () -> new Sql("select 1", List.of(), t, null,
                List.of(), null, java.util.Map.of("0".repeat(64), "[]")));
        assertTrue(unread.getMessage().contains("no slot binds"), unread.getMessage());
    }

    @Test
    void thePlatformsEngineReadsBack_withNoSetup() {
        Target t = new Target(new Database.Platform(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM), null), List.of("SET TimeZone='UTC'"), List.of(), null, null, null);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.VALUE,
                List.of(new Column("value", "Integer", new Multiplicity(1, 1), "BIGINT", null, null)), new Sql("select 1", List.of(), t, null)));
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
    }

    /** A raise site's every operand kind reads back as written (stage B's B1, 2026-11-20): a literal by its Pure kind,
     *  a Float and a Decimal as text (never a JSON number), and a computed one as its position alone. */
    @Test
    void aSitesOperandsOfEveryKindReadBack() {
        Target t = new Target(new Database.Platform(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM), null),
                List.of(), List.of(), null, null, null);
        List<Operand> every = List.of(new Operand.Text("label"), new Operand.Int(-7), new Operand.Flt(0.1 + 0.2),
                new Operand.Dec(new java.math.BigDecimal("12.3400")), new Operand.Bool(true), new Operand.Day("2016-12-32"),
                new Operand.Instant("2017-01-01T10:30:00+0000"), Operand.Computed.IT);
        Sql sql = new Sql("select 1", List.of(), t, null).raising(List.of(
                new ExecutionPlan.Site(1, com.legend.sql.RaiseKind.DIVIDE_BY_ZERO, every),
                new ExecutionPlan.Site(2, com.legend.sql.RaiseKind.SHIFT_OUT_OF_RANGE, List.of()),
                new ExecutionPlan.Site(3, com.legend.sql.RaiseKind.PRODUCT_NOT_FOUND, List.of(new Operand.Text("t::Desk.trades"),
                        new Operand.Text("t::Prod"), Operand.Computed.IT), List.of("2003", "2143"))));
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.VALUE,
                List.of(new Column("value", "Integer", new Multiplicity(1, 1), "BIGINT", null, null)), sql));
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
        assertTrue(PlanJson.write(plan).contains("{\"float\":\"0.30000000000000004\"}"), PlanJson.write(plan));
        assertTrue(PlanJson.write(plan).contains("{\"decimal\":\"12.3400\"}"), PlanJson.write(plan));
        // what tells a site is written where the statement raises no token for it, and nowhere else
        assertEquals(2, PlanJson.write(plan).split("\"codes\":", -1).length, PlanJson.write(plan));
    }

    /** A statement that goes alone reads back with what a request gives beside it, and one that does not says nothing of it;
     *  one that binds a value never goes alone. */
    @Test
    void aStatementThatGoesAloneSaysWhatItIsSentBeside() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        Sql alone = new Sql("select 1", List.of(), t, null, List.of(), null, Map.of(), List.of(), null,
                Map.of("TIMEZONE", "UTC"), null, List.of());
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), alone));
        String json = PlanJson.write(plan);
        assertTrue(json.contains(",\"alone\":{\"TIMEZONE\":\"UTC\"}"), json);
        assertEquals(Map.of("TIMEZONE", "UTC"), ((TdsResult) PlanJson.read(json).root()).sql().alone());
        assertTrue(!PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null)))).contains("alone"));
        List<Slot> bound = List.of(new Slot("n", new ExecutionPlan.Binding.One("BIGINT", null)));
        assertThrows(IllegalArgumentException.class, () -> new Sql("select ?", bound, t, null, List.of(), null, Map.of(),
                List.of(), null, Map.of(), null, List.of()));
    }

    /** What follows a sequence's changes reads back, each with the table whose files it joins; and a sequence with none says
     *  nothing of it. */
    @Test
    void aSequenceReadsBackWithWhatItJoinsAfter() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        List<ExecutionPlan.Node> steps = List.of(new ExecutionPlan.Update(new Sql("update T set ID = 1", List.of(), t, null), null),
                new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 1", List.of(), t, null)));
        ExecutionPlan plan = ExecutionPlan.writing(List.of(), new Sequence(List.of(), steps, List.of(new Sequence.Joining("desk.T",
                new ExecutionPlan.Effect(new Sql("select join_files('T')", List.of(), t, null))))));
        String json = PlanJson.write(plan);
        assertTrue(json.contains("\"after\":[{\"joins\":\"desk.T\","), json);
        assertEquals(plan, PlanJson.read(json));
        assertTrue(!PlanJson.write(ExecutionPlan.writing(List.of(), new Sequence(steps))).contains("after"));
    }

    /** A statement asked after others reads back with them, in their order, and one that is not says nothing of them. */
    @Test
    void aStatementReadsBackWithThoseSentBeforeIt() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        Sql asked = new Sql("select getvariable('a') + getvariable('b')", List.of(), t, null)
                .after(List.of("SET VARIABLE a = 1", "SET VARIABLE b = 2"));
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), asked));
        String json = PlanJson.write(plan);
        assertTrue(json.contains(",\"before\":[\"SET VARIABLE a = 1\",\"SET VARIABLE b = 2\"]"), json);
        assertEquals(asked.before(), ((TdsResult) PlanJson.read(json).root()).sql().before());
        assertTrue(!PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null)))).contains("before"));
    }

    /** A statement that takes values reads back with each named once, of each kind; one that takes none names none. */
    @Test
    void aStatementReadsBackWithItsValuesNamed() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        List<Slot> slots = List.of(new Slot("", new ExecutionPlan.Binding.Key(1)), new Slot("n", new ExecutionPlan.Binding.One("BIGINT", null)));
        List<ExecutionPlan.Region> regions = List.of(new ExecutionPlan.Region(7, 12, "", ", ", "NULL", 0, 1, List.of(12)));
        ExecutionPlan.Named named = new ExecutionPlan.Named("select ($2)[1 + ] = c, $1",
                List.of(new ExecutionPlan.Named.Value.Parameter("n", false, true), new ExecutionPlan.Named.Value.Parameter("s", true, false),
                        new ExecutionPlan.Named.Value.Keys(1), new ExecutionPlan.Named.Value.Payload("d1")),
                List.of(new ExecutionPlan.Region(7, 21, "", ", ", null, 0, 0, List.of(16))));
        Sql body = new Sql("select ? = c, ?", slots, t, null, regions, null, Map.of(), List.of(), null, null, named,
                List.of());
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new ExecutionPlan.Keyed(new Sql("select k, k", List.of(), t, null),
                List.of("key", "name"), List.of(new ExecutionPlan.Keyed.PerKey(new Column("n", "Integer", new Multiplicity(1, 1), "BIGINT",
                        null, null), 1, "n")), 0, body, ExecutionPlan.Keyed.Snapshot.NONE, null));
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
        assertTrue(!PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select ?", List.of(slots.get(1)), t, null)))).contains("named"));
        assertThrows(IllegalArgumentException.class, () -> new Sql("select 1", List.of(), t, null, List.of(), null, Map.of(),
                List.of(), null, null, named, List.of()));
    }

    /** The settings a target's database must have (the C checkpoint's SHOULD-FIX 3, 2026-11-12: H2's MODE and null
     *  ordering, the database's, whose SET would commit a caller's transaction) are the plan's data: each a name and a
     *  value, with the statement that reads them back; written only where a target declares them. */
    @Test
    void aTargetsDatabaseSettingsReadBack_writtenOnlyWhereDeclared() {
        ExecutionPlan.DatabaseSettings settings = new ExecutionPlan.DatabaseSettings(List.of(
                new ExecutionPlan.Setting("A_SETTING", "ON"), new ExecutionPlan.Setting("B_SETTING", "HIGH")),
                "SELECT NAME, VALUE FROM SETTINGS");
        Target t = new Target(new Database.Platform(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM), null),
                List.of(), List.of(), null, settings, null);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null)));
        String json = PlanJson.write(plan);
        assertEquals(plan, PlanJson.read(json));
        assertTrue(json.contains("\"settings\":{\"required\":[{\"name\":\"A_SETTING\",\"value\":\"ON\"},"
                + "{\"name\":\"B_SETTING\",\"value\":\"HIGH\"}],\"readBack\":\"SELECT NAME, VALUE FROM SETTINGS\"}"), json);
        Target none = new Target(t.database(), List.of(), List.of(), null, null, null);
        assertTrue(!PlanJson.writeTarget(none).contains("settings"), PlanJson.writeTarget(none));
        assertTrue(!PlanJson.writeTarget(none).equals(PlanJson.writeTarget(t)), "two targets whose settings differ");
    }

    @Test
    void theGraphsSystemDatabaseReadsBack() {
        // the test-is-the-product plan's M10a: a test body reading the metamodel store runs on the graph's system
        // database on its engine; the plan names it by type alone (the one who opens it holds the session)
        Target t = new Target(new Database.System(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM), "a-graph"),
                List.of(), List.of(), null, null, null);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null)));
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)));
        assertTrue(PlanJson.write(plan).contains("\"_type\":\"system\""), PlanJson.write(plan));
    }

    @Test
    void aStatementsStepIsAContentBlobOfStatements() {
        var refused = assertThrows(IllegalArgumentException.class, () -> new LoadStep.Statements(new DataRef(
                DataRef.Namespace.RESOURCE, "x.json", "0".repeat(64), 2, DataRef.Statements.JSON), "the data of x"));
        assertTrue(refused.getMessage().contains("a CONTENT blob of statements"), refused.getMessage());
        var empty = assertThrows(IllegalArgumentException.class, () -> DataRef.Statements.decode("[]"));
        assertTrue(empty.getMessage().contains("non-empty JSON array of strings"), empty.getMessage());
    }

    @Test
    void theTypedTreeIsNotWrittenYet() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String json = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null))));
        // 8 since 2026-10-20: the keyed result, per-key regions, a key's cell (the dynamic pivot's probe plan); 9 the
        // same day: the keyed result's cells named as its statements write them (keyFields, an output's field); 12
        // since 2026-10-27: a typed result's shape (a relation's rows, a value's elements, a graph fetch's objects); 13
        // the same day: a text result is Pure's TDS text alone; 14 the same day: no text result at all; 15 the same day:
        // the effect node (a statement sent for what it does, the body driver's effects on the plan); 16 the same day: a
        // keyed result's per-key columns placed among its fixed ones; 17 since 2026-10-28: a column's written-precision
        // fact (the result boundary program's R2, the start page's S1.4 item 1); 18 since 2026-10-29: the fact's
        // MINIMAL value, a value root's instant; 19 the same day: the LITERAL slot word retired (track L's L2); 20 since
        // 2026-10-30: the verdicts node (the planner-driver seam program's S1b); 21 the same day: a constant side's
        // folded flag (S2f); 22 the same day: a keyed result's key source, a statement's rows or its reported columns
        // (S3c, a raw grid's); 23 since 2026-10-31: the constant node (the test-is-the-product plan's M2, MV12); 24 the
        // same day: an effect's script, the seed step, a verdict group's savepoint (M3b, B12); 27 since 2026-11-08: the
        // verdict group and the branch leave for the test plan's own format (the plan-as-data design's step 3); 28 the
        // same day: the system database names its store by its content's key (step 7); 29 the same day: a declared or
        // platform database carries its project's identity (hole 7); 30 since 2026-11-09: whether the plan writes (slice 5);
        // 31 the same day: the load node and a file's load by reference (docs/DATA_IN_THE_PLAN_2026_11_09.md L1); 32
        // the same day: a reference's declared format, an object, and the one streamed delivery (L2); 33 the same day: a
        // PER_TRANSACTION load, the system catalog's registration (L4b); 38 since 2026-11-10: the model's data a load
        // step of statements, a content blob by digest, the rows step and format gone (A2)
        // 39 the same day: a file's load the database's reading of it alone (A3); 40 the same day: a statements step
        // names its data (A4); 41 the same day: a date bound as its text carries no digit count (A7, S181); 42 the same
        // day: a column's store type an object (the A checkpoint's tenets audit, 3); 43 since 2026-11-11: a list's array
        // binding of dates carries the digits its database keeps of an element (the A delta audit's 2, S181); 44 the
        // same day: a sourceUrl's form and the SOURCE load (B2a and its audit); 45 the same day: a plan's release (the
        // second audit's S12); 46 the same day: a slot's bound data: payload (the dialect's delivery); 47 the same day
        // (B3): a host's own file (HOST, its upload formats) and the HOST_SESSION load; 48 the same day (the JSON pass,
        // over 47 when the two merged): the payload named by its digest, its text the statement's content; 49 since
        // 2026-11-12: a target's database settings (the C checkpoint's SHOULD-FIX 3); 50 the same day: a target's
        // transaction, the statements a host opens one with (the re-audit's S8); 51 the same day: a stream step's
        // statement the planner's own plan of the snapshot's pull (the user's ruling); 52 since 2026-11-13: a raise's
        // message as its kind and operands in a statement's tree (phase D's D1.1, merged onto 51); 53 since 2026-11-13 (E-4):
        // every cast's and case's reason; 54 since 2026-11-15: a plan's raises, each kind its statements can send to its
        // sentence (phase D's option (D), its number after E's); 55 since 2026-11-16: each statement's raises (S1); 56 since 2026-11-16: each statement's raise
        // sites, a raise a bare token (phase D's Phase 2); 57 since 2026-11-17: a decimal column's digits (the host train); 58 since 2026-11-18: a site carries no upstream
        // words (K10); 59 since 2026-11-20: a site carries its operands and no words, the plan's raises its kinds (B1);
        // 60 since 2026-11-21: a site carries no where, the plan's text components no prose (stage B's BE); 61 since
        // 2026-11-25: no raise record carries words as data, CONSTRAINT_UNEVALUABLE went (B2b's S7a); 62 since 2026-12-10:
        // the typed SQL tree's listElements source (the heavy-failures program's C3); 63 since 2026-12-18: a statement's
        // request (docs/designs/2026-12-17-deephaven-statement-request.md, amended the same day); 64 since 2026-12-19: a
        // request's reads of a table its session holds, and the tree's held source (phase 5 of the Deephaven landing,
        // its first unit: docs/designs/2026-12-18-deephaven-landing-phase-5.md); 65 since 2026-12-22: a delivered file's
        // bytes sent to its database (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 2); 66 since 2026-12-24: a
        // csv format's header lines, its escape, and none or one quote (the same page's step 2(f)); 67 since 2026-12-24: a
        // JSON array's keys in the tree are a statement's sort keys (docs/designs/2026-12-24-graph-fetch-order.md); 68
        // since 2026-12-25: a load's step says where a file is that its database reads by itself
        // (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 5); 70 since 2026-12-26: a statement that asks
        // nothing of its session says so (docs/designs/2026-12-26-query-from-anywhere.md, step 1); 71 the same day: a
        // delivered file's text is the one value of a statement (the same page's step 2); 74 since 2026-12-28: a sequence's
        // statements sent first, and a connection's catalogs (docs/designs/2026-12-27-iceberg-tables.md); 75 since
        // 2026-12-29: a site told by its database's codes (docs/designs/2026-12-29-lite-reads-a-product-as-it-is-deployed.md);
        // 76 since 2026-12-30: a site's operand that is one of several the plan holds, a delivery's files
        // (docs/designs/2026-12-29-getting-data-in.md, step 2)
        assertTrue(json.startsWith("{\"format\":\"legend-lite-plan\",\"version\":76,"), json);
    }

    /** A target on a database that is sent requests, with nothing else said: found by asking each type, so the test
     *  names no database (a database is named by its owners alone: SystemDialectLeakRatchetTest). */
    private static Target sentRequests() {
        DatabaseType type = Arrays.stream(DatabaseType.values()).filter(DatabaseType::sentRequests).findFirst()
                .orElseThrow(() -> new AssertionError("no database is sent requests"));
        return new Target(new Database.Platform(type, null), List.of(), List.of(), null, null, null);
    }

    /** A STATEMENT SENT AS ITS REQUEST ROUND-TRIPS (v63, 2026-12-18: the statement-request design): its request -- the
     *  bytes, each export with its place, its operation and the store's table it reads, the answers, the identity --
     *  is written and read back as it was; the statement's text and its raise sites beside it. A statement of a
     *  database sent text writes no request, and its target is as every target is (the design's amendment: what a
     *  session sends around its statements is its driver's, in no plan). */
    @Test
    void aStatementsRequestRoundTrips() {
        ExecutionPlan.Request request = new ExecutionPlan.Request("AAAAAAAAAAAAAAAAAAAAAAAA",
                List.of(new ExecutionPlan.Request.Export(2, 0, new ExecutionPlan.Request.Declared("trades", List.of(
                                new ExecutionPlan.Request.DeclaredColumn("t0__id", "id", "int", "INTEGER")))),
                        new ExecutionPlan.Request.Export(10, 2, null)),
                3, "ab".repeat(32));
        Sql sent = new Sql("{\"ops\": []}", List.of(), sentRequests(), null, List.of(), null, java.util.Map.of(),
                List.of(), request);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), sent));
        String json = PlanJson.write(plan);
        assertTrue(json.contains("\"request\":{\"bytes\":\"AAAAAAAAAAAAAAAAAAAAAAAA\",\"exports\":[{\"at\":2,\"op\":0,"
                + "\"declared\":{\"table\":\"trades\",\"columns\":[{\"name\":\"t0__id\",\"column\":\"id\",\"type\":\"int\","
                + "\"declared\":\"INTEGER\"}]}},{\"at\":10,\"op\":2}],\"answers\":3,\"identity\":\"" + "ab".repeat(32) + "\"}"), json);
        assertEquals(plan, PlanJson.read(json));
        Sql read = ((TdsResult) PlanJson.read(json).root()).sql();
        assertEquals(request, read.request());
        assertEquals(sent.statement(), read.statement());
        assertEquals(json, PlanJson.write(PlanJson.read(json)));
        // a statement of a database sent text writes none
        Target text = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String plain = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), text, null))));
        assertTrue(!plain.contains("\"request\""), plain);
        // a key the planner never writes in it is refused by name, as a target's is; and a target's session requests,
        // which a v63 plan carried until the amendment, are no key of a target
        var refused = assertThrows(IllegalArgumentException.class,
                () -> PlanJson.read(json.replace("\"answers\":3", "\"answers\":3,\"kept\":true")));
        assertTrue(refused.getMessage().contains("a statement's request has no key kept"), refused.getMessage());
        assertThrows(IllegalArgumentException.class, () -> PlanJson.read(json.replace("\"loads\":[]",
                "\"loads\":[],\"requests\":{}")));
    }

    /** A REQUEST THAT READS A TABLE ITS SESSION HOLDS ROUND-TRIPS (v64, 2026-12-19: phase 5 of the Deephaven landing,
     *  its first unit, docs/designs/2026-12-18-deephaven-landing-phase-5.md): each read, the place the session writes
     *  the number it holds the table under and that table's identity, written after the identity and read back as it
     *  was; a request that reads none writes no {@code reads}, and an empty one is no spelling the planner writes. Its
     *  record holds each read's place inside its bytes and apart from every other place. */
    @Test
    void aRequestsReadsOfAHeldTableRoundTrip() {
        ExecutionPlan.Request request = new ExecutionPlan.Request("AAAAAAAAAAAAAAAAAAAAAAAA",
                List.of(new ExecutionPlan.Request.Export(10, 1, null)), 2, "ab".repeat(32),
                List.of(new ExecutionPlan.Request.Read(2, "cd".repeat(32))));
        Sql sent = new Sql("{\"ops\": []}", List.of(), sentRequests(), null, List.of(), null, java.util.Map.of(),
                List.of(), request);
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(), sent));
        String json = PlanJson.write(plan);
        assertTrue(json.contains("\"answers\":2,\"identity\":\"" + "ab".repeat(32) + "\",\"reads\":[{\"at\":2,"
                + "\"identity\":\"" + "cd".repeat(32) + "\"}]}"), json);
        assertEquals(plan, PlanJson.read(json));
        assertEquals(json, PlanJson.write(PlanJson.read(json)));
        var empty = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(json.replace(
                "\"reads\":[{\"at\":2,\"identity\":\"" + "cd".repeat(32) + "\"}]", "\"reads\":[]")));
        assertTrue(empty.getMessage().contains("a request that reads no held table carries no reads"),
                empty.getMessage());
        var other = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(json.replace("{\"at\":2,",
                "{\"at\":2,\"op\":0,")));
        assertTrue(other.getMessage().contains("a request's read of a held table has no key op"), other.getMessage());
        // a read's place outside the bytes, or at an export's place; an identity that is no SHA-256
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(1, 0, null)), 1, "0".repeat(64),
                List.of(new ExecutionPlan.Request.Read(5, "0".repeat(64)))));
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(1, 0, null)), 1, "0".repeat(64),
                List.of(new ExecutionPlan.Request.Read(1, "0".repeat(64)))));
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request.Read(1, "none"));
    }

    /** A REQUEST'S PLACES NEVER OVERLAP (PR #377's audit, 2026-12-19): each place is four bytes the session writes a
     *  number into, so a place that starts inside another would have one number written over the other. An export's
     *  place overlapping another export's is refused by name, and so is a read's overlapping an export's or another
     *  read's; places side by side, four bytes apart, are each a place of its own. */
    @Test
    void aRequestsPlacesNeverOverlap() {
        String bytes = "AAAAAAAAAAAAAAAAAAAAAAAA"; // eighteen bytes
        String identity = "ab".repeat(32);
        // side by side: 2 to 5, 6 to 9, 10 to 13, 14 to 17
        ExecutionPlan.Request sideBySide = new ExecutionPlan.Request(bytes,
                List.of(new ExecutionPlan.Request.Export(2, 0, null), new ExecutionPlan.Request.Export(6, 1, null)), 2,
                identity, List.of(new ExecutionPlan.Request.Read(10, identity), new ExecutionPlan.Request.Read(14,
                        identity)));
        assertEquals(2, sideBySide.reads().size());
        // an export at 5, inside the one at 2 (2 to 5): refused, where only one at 2 was until the audit
        var exports = assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request(bytes,
                List.of(new ExecutionPlan.Request.Export(2, 0, null), new ExecutionPlan.Request.Export(5, 1, null)), 2,
                identity));
        assertTrue(exports.getMessage().contains("a request exports an operation once, at a place of its own (four"
                + " bytes no other place overlaps): 5, 1"), exports.getMessage());
        // a read at 3, whose four bytes run into the export at 6
        var read = assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request(bytes,
                List.of(new ExecutionPlan.Request.Export(6, 0, null)), 1, identity,
                List.of(new ExecutionPlan.Request.Read(3, identity))));
        assertTrue(read.getMessage().contains("a request's read of a held table is a place of its own in its 18 bytes"
                + " (four bytes no other place overlaps): 3"), read.getMessage());
        // a read at 12, inside the read at 10
        var reads = assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request(bytes,
                List.of(new ExecutionPlan.Request.Export(2, 0, null)), 1, identity,
                List.of(new ExecutionPlan.Request.Read(10, identity), new ExecutionPlan.Request.Read(12, identity))));
        assertTrue(reads.getMessage().contains("a request's read of a held table is a place of its own in its 18 bytes"
                + " (four bytes no other place overlaps): 12"), reads.getMessage());
    }

    /** THE PLAN'S RECORDS HOLD THE PAIRING (the statement-request design's proof): a statement carries a request exactly
     *  when its database is one sent requests ({@code DatabaseType.sentRequests}); a request's exports are places
     *  inside its bytes, the last its last operation; a statement sent as its request is never handed out as text. */
    @Test
    void aRequestComesExactlyWithADatabaseSentRequests() {
        Target text = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        ExecutionPlan.Request request = new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(1, 0, null)), 1, "0".repeat(64));
        // a request on a database sent text, and a statement with none on one sent requests
        assertThrows(IllegalArgumentException.class, () -> new Sql("x", List.of(), text, null, List.of(), null,
                java.util.Map.of(), List.of(), request));
        assertThrows(IllegalArgumentException.class, () -> new Sql("x", List.of(), sentRequests(), null));
        Sql sent = new Sql("x", List.of(), sentRequests(), null, List.of(), null, java.util.Map.of(), List.of(), request);
        // never its text in the request's place
        assertThrows(com.legend.error.NotImplementedException.class, sent::planned);
        // a place outside the bytes, a result that is not the last operation, an identity that is no SHA-256
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(5, 0, null)), 1, "0".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(1, 0, null)), 2, "0".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> new ExecutionPlan.Request("AAAAAAAAAAA=",
                List.of(new ExecutionPlan.Request.Export(1, 0, null)), 1, "none"));
    }

    /** A v55 plan (each statement's raises a kind's name in its text) is refused by its version, never read as a v56
     *  one whose statements declare no site (the P2 checkpoint audit's S1, 2026-11-16; phase D's Phase 2, the same
     *  day); a v56 plan (an edge site's upstream words in it) likewise, never read as a v58 one (K10, 2026-11-18); a v58
     *  plan (each site's product words in it) likewise, never read as a v59 one (stage B's B1, 2026-11-20); a v59 plan
     *  (a site's where, a load's and a payload's prose) never read as a v60 one (stage B's BE, 2026-11-21); a v60 plan
     *  (a raise record's words as data, CONSTRAINT_UNEVALUABLE) never read as a v61 one (B2b's S7a, 2026-11-25); a v61
     *  plan (no listElements source) never read as a v62 one (C3, 2026-12-10); a v62 plan (no statement's request)
     *  never read as a v63 one (the statement-request design, 2026-12-18); a v63 plan (no request's reads of a held
     *  table) never read as a v64 one (phase 5 of the Deephaven landing, its first unit, 2026-12-19); a v64 plan never
     *  read as a v65 one; a v65 plan (a csv format of one header line and a quote, always) never read as a v66 one; a
     *  v66 plan (a JSON array's keys of their own) never read as a v67 one; a v67 plan (no file its database reads where
     *  it is) never read as a v68 one; a v68 plan (no count behind a raise's token) never read as a v69 one; a v69 plan
     *  never read as a v70 one; a v70 plan never read as a v71 one; a v71 plan never read as a v72 one;
     *  a v73 plan never read as a v74 one; a v74 plan never read as a v75 one; a v75 plan
     *  never read as a v76 one. */
    @Test
    void aV55PlanIsRefusedByItsVersion() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String json = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null))));
        for (int old : List.of(55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75)) {
            String older = json.replace("\"version\":76,", "\"version\":" + old + ",");
            assertTrue(!older.equals(json), json);
            var refused = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(older));
            assertTrue(refused.getMessage().contains("not a legend-lite-plan v76 plan (format legend-lite-plan, version "
                    + old + ")"), refused.getMessage());
        }
    }

    /** A column of no precise decimal writes no {@code decimal} key, and reads back null (2026-11-18, the orchestrator's
     *  ruling (A): omitted when null, a codec form, not a format change -- lean SQL's G3). */
    @Test
    void aColumnOfNoDecimalWritesNoDecimalKeyAndReadsBackNull() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String json = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION,
                List.of(new Column("x", "Integer", new Multiplicity(1, 1), "BIGINT", null, null)),
                new Sql("select 1", List.of(), t, null))));
        assertTrue(!json.contains("\"decimal\""), json);
        TdsResult read = (TdsResult) PlanJson.read(json).root();
        assertEquals(null, read.columns().get(0).decimal(), json);
    }

    @Test
    void anotherFormatIsRefusedByName() {
        var refused = assertThrows(IllegalArgumentException.class,
                () -> PlanJson.read("{\"_type\":\"simple\",\"rootExecutionNode\":{}}"));
        assertTrue(refused.getMessage().contains("not a legend-lite-plan v76 plan"), refused.getMessage());
    }

    /**
     * A PRODUCT PLAN CARRIES NO BRANCH (the C final audit's J10, 2026-11-12): a product query's {@code if} stays the
     * database's {@code CASE}. The type system makes a branch in a product plan impossible -- {@link ExecutionPlan.Node}
     * is sealed and none of its types branches -- so no planted violator can compile; this pins the sealed list, so a
     * branch node added to it fails here by name. A test plan's branch ({@code TestPlan.Branch}) is a test step, never a
     * product node.
     */
    @Test
    void aProductPlanCarriesNoBranch() {
        assertEquals(java.util.Set.of(ExecutionPlan.Sequence.class, ExecutionPlan.TdsResult.class,
                ExecutionPlan.Keyed.class, ExecutionPlan.Update.class, ExecutionPlan.Check.class,
                ExecutionPlan.Effect.class, ExecutionPlan.Load.class, ExecutionPlan.Constant.class),
                java.util.Set.of(ExecutionPlan.Node.class.getPermittedSubclasses()),
                "a product plan's node types: a new one (a branch) is a decision, never an addition in passing");
        org.junit.jupiter.api.Assertions.assertFalse(ExecutionPlan.Node.class.isAssignableFrom(
                com.legend.testexecutionplan.TestPlan.Branch.class), "a test plan's branch is no product node");
    }

    /** A key a target does not have is refused by name, never ignored (the C final audit's J4, 2026-11-12: a misspelled
     *  {@code settings} read as a target that declares none). */
    @Test
    void aTargetsUnknownKeyIsRefusedByName() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String json = PlanJson.write(ExecutionPlan.reading(List.of(), new TdsResult(TdsResult.Shape.RELATION, List.of(),
                new Sql("select 1", List.of(), t, null))));
        assertTrue(json.contains("\"session\":["), json);
        var refused = assertThrows(IllegalArgumentException.class,
                () -> PlanJson.read(json.replace("\"session\":[", "\"setings\":{},\"session\":[")));
        assertEquals("a target has no key setings", refused.getMessage());
    }

    @Test
    void aParameterWithoutItsEnumValuesIsRefused_neverReadAsNone() {
        Target t = target(new ConnectionSpecification.InMemory(), new AuthenticationSpec.TestAuth());
        String json = PlanJson.write(ExecutionPlan.reading(List.of(new Parameter("s", "model::Status",
                new Multiplicity(1, 1), List.of("A"))), new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 1", List.of(), t, null))))
                .replace(",\"enumValues\":[\"A\"]", "");
        assertThrows(RuntimeException.class, () -> PlanJson.read(json));
    }

    @Test
    void anEarlierVersionIsRefused() {
        for (int version = 1; version <= 17; version++) {
            int v = version;
            var refused = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(
                    "{\"format\":\"legend-lite-plan\",\"version\":" + v + ",\"parameters\":[],\"root\":{}}"));
            assertTrue(refused.getMessage().contains("(format legend-lite-plan, version " + v + ")"),
                    refused.getMessage());
        }
    }

    /** The load section (the M1 correctness audit's C2, 2026-11-09): several targets naming one load write it once and
     *  read back as one; a section naming an identity twice, a target naming an identity the section lacks, and two
     *  contents under one identity are each refused by name. */
    @Test
    void theLoadSectionWritesEachLoadOnce_andRefusesWhatIsNotOneLoadPerIdentity() {
        Target bare = new Target(new Database.Platform(com.legend.planner.ConnectionPlans.type(Databases.PLATFORM),
                null), List.of(), List.of(), null, null, null);
        Target t = com.legend.planner.LoadPlanner.withLoads(bare, List.of(new LoadStep.Statement("create table T(ID INT)")));
        String identity = t.loads().get(0).identity();
        ExecutionPlan plan = ExecutionPlan.reading(List.of(), new Sequence(List.of(
                new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 1", List.of(), t, null)),
                new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 2", List.of(), t, null)))));
        String json = PlanJson.write(plan);
        assertEquals(json.indexOf("create table T(ID INT)"), json.lastIndexOf("create table T(ID INT)"), json);
        assertTrue(json.contains("create table T(ID INT)"), json);
        assertEquals(plan, PlanJson.read(json));
        // the section naming one identity twice
        // the section runs to the plan's raises (v53), which follow it
        String section = json.substring(json.indexOf("\"loads\":[{"), json.indexOf(",\"raises\":"));
        String twice = json.replace("\"loads\":[{", "\"loads\":[" + section.substring("\"loads\":[".length(),
                section.length() - 1) + ",{");
        IllegalArgumentException dup = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(twice));
        assertTrue(dup.getMessage().contains("names a load twice"), dup.getMessage());
        // a target naming a load the section lacks
        String dangling = json.replace("\"loads\":[\"" + identity + "\"]", "\"loads\":[\"load:absent\"]");
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () -> PlanJson.read(dangling));
        assertTrue(missing.getMessage().contains("does not hold"), missing.getMessage());
        // two contents under one identity, when the plan is written
        ExecutionPlan.Load other = new ExecutionPlan.Load(identity, ExecutionPlan.Load.Cadence.PER_ACQUISITION,
                List.of(new LoadStep.Statement("create table U(ID INT)")), bare, java.util.Map.of());
        ExecutionPlan clash = ExecutionPlan.reading(List.of(), new Sequence(List.of(
                new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 1", List.of(), t, null)),
                new TdsResult(TdsResult.Shape.RELATION, List.of(), new Sql("select 2", List.of(),
                        new Target(bare.database(), bare.session(), List.of(other), null, null, null), null)))));
        IllegalStateException differ = assertThrows(IllegalStateException.class, () -> PlanJson.write(clash));
        assertTrue(differ.getMessage().contains("two loads of one identity differ"), differ.getMessage());
    }
}
