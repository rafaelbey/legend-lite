// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;

import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code graphFetchChecked} defect reporting witnesses (type audit D102).
 *
 * <p>The defect CASE must treat a SQL-NULL predicate as the engine's
 * generated checker treats a mid-evaluation throw: a required property
 * absent on the wire yields the catch-branch defect {@code Unable to
 * evaluate constraint [id]: data not available - check your mappings}
 * (referee: legendJavaPlatformBinding shared/constraints.pure
 * generateConstraintMethod). Before the fix, {@code NOT NULL} was
 * not-true and an object violating EVERY constraint reported
 * {@code "defects":[]}.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class GraphFetchCheckedIntegrationTest {

    private Sessions.Session conn;

    @BeforeEach
    void setUp() {
        conn = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(conn)) {
            s.execute("CREATE TABLE T_EDGE (ID INTEGER PRIMARY KEY,"
                    + " S_STRING VARCHAR(100), S_INT INTEGER)");
            s.execute("INSERT INTO T_EDGE VALUES (1, 'plain', 5),"
                    + " (2, '', -3), (5, NULL, NULL)");
            // REDUCERS over a navigation inside a constraint: firms and their employees
            s.execute("CREATE TABLE T_FIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))");
            s.execute("CREATE TABLE T_PERSON (ID INTEGER PRIMARY KEY, FIRST_NAME VARCHAR(100),"
                    + " LAST_NAME VARCHAR(100), FIRM_ID INTEGER)");
            s.execute("INSERT INTO T_FIRM VALUES (1, 'Dupes'), (2, 'Clean'), (3, 'Empty'), (4, 'Mono'),"
                    + " (5, 'MatchThenNone'), (6, 'NoneThenMatch'), (7, 'MissThenNone'), (8, 'NoneThenMiss')");
            s.execute("INSERT INTO T_PERSON VALUES (1, 'Ann', 'Smith', 1), (2, 'Ann', 'Smith', 1),"
                    + " (3, 'Bob', 'Jones', 1), (4, 'Ann', 'Smith', 2), (5, 'Ann', 'Stone', 2), (6, 'Cher', NULL, 4),"
                    + " (11, 'Dan', 'Longname', 5), (12, 'Eve', NULL, 5), (14, 'Dan', 'Longname', 6), (13, 'Eve', NULL, 6),"
                    + " (15, 'Fay', 'Li', 7), (16, 'Gus', NULL, 7), (18, 'Fay', 'Li', 8), (17, 'Gus', NULL, 8)");
            // NESTED constraints: persons -> firm (to-one) -> addresses (to-many)
            s.execute("CREATE TABLE T_NFIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))");
            s.execute("CREATE TABLE T_NPERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100),"
                    + " FIRM_ID INTEGER)");
            s.execute("CREATE TABLE T_NADDRESS (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER,"
                    + " STREET VARCHAR(100))");
            s.execute("INSERT INTO T_NFIRM VALUES (1, 'Good Firm'), (2, '')");
            s.execute("INSERT INTO T_NPERSON VALUES (1, 'Ann', 1), (2, 'Bob', 2), (3, 'Cid', NULL)");
            s.execute("INSERT INTO T_NADDRESS VALUES (1, 1, 'Main St'), (2, 1, ''), (3, 1, 'Side St')");
        }
    }

    @AfterEach
    void tearDown() {
        if (conn != null && !Sessions.closed(conn)) {
            conn.close();
        }
    }

    private static final String MODEL = """
            ###Pure
            Class test::Edge
            [
              posInt: $this.sInt > 0,
              nonEmptyStr: $this.sString != ''
            ]
            { id: Integer[1]; sString: String[1]; sInt: Integer[1]; }

            ###Relational
            Database store::DB
            (
                Table T_EDGE (ID INTEGER PRIMARY KEY, S_STRING VARCHAR(100), S_INT INTEGER)
            )
            ###Mapping
            Mapping test::M
            (
                test::Edge: Relational
                {
                    ~mainTable [store::DB] T_EDGE
                    id: [store::DB] T_EDGE.ID,
                    sString: [store::DB] T_EDGE.S_STRING,
                    sInt: [store::DB] T_EDGE.S_INT
                }
            )
            ###Connection
            RelationalDatabaseConnection store::Conn { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime test::RT { mappings: [ test::M ]; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    private String checkedJson() {
        Lean.Result r = Lean.run(MODEL, """
                test::Edge.all()
                    ->graphFetchChecked(#{test::Edge {id, sString, sInt}}#)
                    ->serialize(#{test::Edge {id, sString, sInt}}#)
                """, "test::RT", conn);
        assertEquals(com.legend.executionplan.ExecutionPlan.TdsResult.Shape.OBJECTS, r.shape());
        return r.json();
    }

    @Test
    void nullPredicateReportsUnableToEvaluateDefects() {
        String json = checkedJson();
        // the all-NULL row (id=5): the comparison constraint cannot
        // evaluate — the engine's catch-branch defect, NOT a clean
        // envelope (pure lane: [] > 0 raises; generated-Java lane:
        // unboxing NPE)
        // the product's defect is its kind's sentence, worded at planning (CONSTRAINT_UNEVALUABLE: the D part 1 audit's
        // S3, 2026-11-15: never the bare kind name in an answer) -- legend-engine's, the one catalog's (stage B's BE,
        // 2026-11-21: until then lite's own, the engine's the edge's)
        assertTrue(json.contains("\"id\":\"posInt\",\"externalId\":null,\"message\":\"Unable to evaluate constraint"
                + " [posInt]: data not available - check your mappings\""),
                "NULL predicate must defect (posInt): " + json);
        // the EQUALITY constraint is pure-faithful null-safe: [] != ''
        // is TRUE, so the absent string SATISFIES nonEmptyStr — its
        // predicate is true, not NULL, and no defect is correct (both
        // referees agree: pure equal is size-aware, the engine's
        // generated equal is null-safe)
        assertFalse(json.contains("\"id\":\"nonEmptyStr\",\"externalId\":null,\"message\":\"Unable to evaluate constraint"),
                "null-safe equality must not defect: " + json);
        assertFalse(json.contains("\"defects\":[],\"value\":{\"id\":5"),
                "the all-NULL object must not report clean: " + json);
    }

    @Test
    void falseAndTrueArmsKeepTheirSpellings() {
        String json = checkedJson();
        // clean row (id=1) keeps the empty defects array
        assertTrue(json.contains("\"defects\":[],\"value\":{\"id\":1"),
                "clean row must report zero defects: " + json);
        // the plainly-violating row (id=2) keeps the engine default
        // violation message and full defect shape
        assertTrue(json.contains(
                        "Constraint :[posInt] violated in the Class Edge"),
                "false predicate must keep the violation defect: " + json);
        assertTrue(json.contains(
                "Constraint :[nonEmptyStr] violated in the Class Edge"),
                "false predicate must keep the violation defect: " + json);
        assertTrue(json.contains("\"ruleDefinerPath\":\"test::Edge\"")
                        && json.contains("\"ruleType\":\"ClassConstraint\"")
                        && json.contains("\"enforcementLevel\":\"Error\""),
                "defect shape must stay engine-shaped: " + json);
        // exactly the all-NULL row's one unable-to-evaluate defect
        assertFalse(json.contains("CONSTRAINT_UNEVALUABLE"), "no bare kind name in an answer: " + json);
        assertEquals(1, json.split("Unable to evaluate constraint", -1).length - 1,
                "only the NULL row's comparison constraint carries"
                        + " unable-to-evaluate: " + json);
    }

    private static final String FIRM_MODEL = """
            ###Pure
            Class test::Person { firstName: String[1]; lastName: String[1]; }
            Class test::Firm
            [
              distinctFirstNames: $this.employees.firstName->isDistinct(),
              distinctByName: $this.employees->isDistinct(#{test::Person {firstName, lastName}}#),
              enoughStaff: $this.employees->map(e | $e.firstName)->size() != 1
            ]
            { legalName: String[1]; employees: test::Person[*]; }
            ###Relational
            Database store::FDB
            (
                Table T_FIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))
                Table T_PERSON (ID INTEGER PRIMARY KEY, FIRST_NAME VARCHAR(100), LAST_NAME VARCHAR(100), FIRM_ID INTEGER)
                Join FirmPerson (T_FIRM.ID = T_PERSON.FIRM_ID)
            )
            ###Mapping
            Mapping test::FM
            (
                test::Person: Relational
                {
                    ~mainTable [store::FDB] T_PERSON
                    firstName: [store::FDB] T_PERSON.FIRST_NAME,
                    lastName: [store::FDB] T_PERSON.LAST_NAME
                }
                test::Firm: Relational
                {
                    ~mainTable [store::FDB] T_FIRM
                    legalName: [store::FDB] T_FIRM.LEGAL_NAME,
                    employees: [store::FDB] @FirmPerson
                }
            )
            ###Connection
            RelationalDatabaseConnection store::FConn { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime test::FRT { mappings: [ test::FM ]; connections: [ store::FDB: [ environment: store::FConn ] ]; }
            """;

    /** A REDUCER over a to-many navigation inside a checked constraint —
     * by leaf path, by tree (pure's isDistinct(collection, tree)), and a
     * mapped reducer — evaluates as one correlated scalar aggregate per
     * object (NavReducer): the constraint's own value, on the database. */
    @Test
    void reducersOverNavigationsInConstraints() {
        Lean.Result r = Lean.run(FIRM_MODEL, """
                test::Firm.all()
                    ->graphFetchChecked(#{test::Firm {legalName}}#)
                    ->serialize(#{test::Firm {legalName}}#)
                """, "test::FRT", conn);
        String json = r.json();
        // Dupes: two 'Ann Smith' → both distinct constraints defect; three
        // employees → enoughStaff holds
        assertTrue(json.contains("\"id\":\"distinctFirstNames\"") && json.contains(
                "\"id\":\"distinctByName\""), "Dupes defects on both distinct forms: " + json);
        int dupesAt = json.indexOf("\"legalName\":\"Dupes\"");
        int cleanAt = json.indexOf("\"legalName\":\"Clean\"");
        int emptyAt = json.indexOf("\"legalName\":\"Empty\"");
        assertTrue(dupesAt > 0 && cleanAt > 0 && emptyAt > 0, "three firms: " + json);
        // Clean: 'Ann Smith' and 'Ann Stone' — first names repeat (defect),
        // full names distinct (no defect); two employees → enoughStaff holds
        String clean = json.substring(Math.max(0, cleanAt - 400), cleanAt);
        assertTrue(clean.contains("distinctFirstNames") && !clean.contains("distinctByName")
                        && !clean.contains("enoughStaff"),
                "Clean: first names repeat, full names distinct: " + clean);
        // Empty: no employees — []->isDistinct() is true, size 0 != 1 holds
        String empty = json.substring(Math.max(0, emptyAt - 200), emptyAt);
        assertTrue(empty.contains("\"defects\":[]"), "Empty firm: no defects: " + empty);
    }
    private static final String NESTED_MODEL = """
            ###Pure
            Class test::Address
            [
              hasStreet: $this.street != ''
            ]
            { street: String[1]; }
            Class test::Firm
            [
              named: $this.legalName != ''
            ]
            { legalName: String[1]; addresses: test::Address[*]; }
            Class test::Person
            [
              hasName: $this.name != ''
            ]
            { name: String[1]; firm: test::Firm[0..1]; }
            ###Relational
            Database store::NDB
            (
                Table T_NFIRM (ID INTEGER PRIMARY KEY, LEGAL_NAME VARCHAR(100))
                Table T_NPERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER)
                Table T_NADDRESS (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, STREET VARCHAR(100))
                Join PersonFirm (T_NPERSON.FIRM_ID = T_NFIRM.ID)
                Join FirmAddress (T_NFIRM.ID = T_NADDRESS.FIRM_ID)
            )
            ###Mapping
            Mapping test::NM
            (
                test::Address: Relational
                {
                    ~mainTable [store::NDB] T_NADDRESS
                    street: [store::NDB] T_NADDRESS.STREET
                }
                test::Firm: Relational
                {
                    ~mainTable [store::NDB] T_NFIRM
                    legalName: [store::NDB] T_NFIRM.LEGAL_NAME,
                    addresses: [store::NDB] @FirmAddress
                }
                test::Person: Relational
                {
                    ~mainTable [store::NDB] T_NPERSON
                    name: [store::NDB] T_NPERSON.NAME,
                    firm: [store::NDB] @PersonFirm
                }
            )
            ###Connection
            RelationalDatabaseConnection store::NConn { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime test::NRT { mappings: [ test::NM ]; connections: [ store::NDB: [ environment: store::NConn ] ]; }
            """;

    /** NESTED-OBJECT constraints (corpus-zero cluster A, 2026-09-12; engine
     * createConstraintCheckingForTree_recurse): every class-typed node of
     * the fetched tree runs its own class's constraints, and a nested
     * defect is hoisted to the root with its path — {propertyName, index}
     * per hop, the element's 0-based index for a to-many, null for a
     * to-one. A person with no firm reports nothing for it. */
    @Test
    void nestedObjectConstraintsHoistWithPath() {
        Lean.Result r = Lean.run(NESTED_MODEL, """
                test::Person.all()
                    ->graphFetchChecked(#{test::Person {name, firm {legalName, addresses {street}}}}#)
                    ->serialize(#{test::Person {name, firm {legalName, addresses {street}}}}#)
                """, "test::NRT", conn);
        String json = r.json();
        // Bob's firm has an empty legal name: the firm's own constraint,
        // hoisted to Bob's envelope under the to-one path
        assertTrue(json.contains("\"id\":\"named\"") && json.contains(
                "\"path\":[{\"propertyName\":\"firm\",\"index\":null}]"),
                "to-one nested defect with its path: " + json);
        // Ann's firm has three addresses, one with an empty street: the
        // address constraint hoisted through firm (to-one) then addresses
        // (to-many), its index the place that address has in the value
        java.util.regex.Matcher place = java.util.regex.Pattern.compile("\"id\":\"hasStreet\".*?\"path\":\\[\\{"
                + "\"propertyName\":\"firm\",\"index\":null},\\{\"propertyName\":\"addresses\",\"index\":(\\d)}]").matcher(json);
        assertTrue(place.find(), "to-many nested defect with its indexed path: " + json);
        // the nested values still serialize as plain objects/arrays
        java.util.regex.Matcher addresses = java.util.regex.Pattern.compile("\"firm\":\\{\"legalName\":\"Good Firm\","
                + "\"addresses\":\\[\\{\"street\":\"(.*?)\"},\\{\"street\":\"(.*?)\"},\\{\"street\":\"(.*?)\"}]").matcher(json);
        assertTrue(addresses.find(), "nested value shape: " + json);
        assertEquals("", addresses.group(1 + Integer.parseInt(place.group(1))), "the defect's element: " + json);
        // Cid has no firm: no defect, firm serializes null
        assertTrue(json.contains("\"defects\":[],\"value\":{\"name\":\"Cid\",\"firm\":null}"),
                "a null to-one child is skipped: " + json);
    }

    /** What a constraint says of itself is in its defect: its external id, level and message. */
    @Test
    void aDefectHasWhatItsConstraintSays() {
        Lean.Result r = Lean.run(MODEL.replace("posInt: $this.sInt > 0,", """
                posInt
                (
                  ~externalId: 'EDGE-1'
                  ~function: $this.sInt > 0
                  ~enforcementLevel: Warn
                  ~message: 'edge ' + $this.id->toString() + ' is not positive'
                ),
                """), """
                test::Edge.all()->filter(e | $e.id == 2)
                    ->graphFetchChecked(#{test::Edge {id}}#)
                    ->serialize(#{test::Edge {id}}#)
                """, "test::RT", conn);
        assertTrue(r.json().contains("{\"id\":\"posInt\",\"externalId\":\"EDGE-1\","
                + "\"message\":\"edge 2 is not positive\",\"enforcementLevel\":\"Warn\","), r.json());
        assertTrue(r.json().contains("{\"id\":\"nonEmptyStr\",\"externalId\":null,"), r.json());
    }

    /** A to-many property with NO values serializes as Pure's empty list, {@code []} (legend-engine's graph fetch
     *  serialization of an empty to-many), never as {@code null}: the homework README §9's finding ('lite's JSON
     *  writes an absent to-many property as null'), probed here at track F (2026-10-29) -- firm 2 has no address. */
    @Test
    void anEmptyToManyPropertySerializesAsAnEmptyList() {
        Lean.Result r = Lean.run(NESTED_MODEL, """
                test::Firm.all()
                    ->graphFetch(#{test::Firm {legalName, addresses {street}}}#)
                    ->serialize(#{test::Firm {legalName, addresses {street}}}#)
                """, "test::NRT", conn);
        String json = r.json();
        assertTrue(json.contains("{\"legalName\":\"\",\"addresses\":[]}"),
                "an empty to-many property is Pure's []: " + json);
        assertTrue(json.contains("\"legalName\":\"Good Firm\",\"addresses\":[{\"street\":\""),
                "a to-many property's elements: " + json);
    }

    private static final String REACHED_MODEL = FIRM_MODEL.replace(
            FIRM_MODEL.substring(FIRM_MODEL.indexOf("Class test::Person"), FIRM_MODEL.indexOf("###Relational")), """
            Class test::Person
            [
              notBob: $this.firstName != 'Bob',
              notOfClean: $this.firm.legalName != 'Clean'
            ]
            { firstName: String[1]; lastName: String[0..1]; }
            Class test::Named [ named: ($this.legalName != 'Dupes') && ($this.id > 0) ] { id: Integer[1]; legalName: String[1]; }
            Class test::Firm extends test::Named
            [
              someAnn: $this.employees->exists(e|$e.firstName == 'Ann'),
              allSmith: $this.employees->forAll(row|$row.lastName == 'Smith'),
              staffed: $this.employees->size() > 0,
              oneOfItsName: $this.employees->filter(e|$e.lastName != $this.legalName)->count() == 2,
              noneOfItsName: !$this.employees->exists(row|$row.lastName == $this.legalName),
              allKnown: $this.employees->forAll(e|$e.lastName->toOne()->length() > 3)
            ]
            { }
            Association test::Employment { firm: test::Firm[1]; employees: test::Person[*]; }
            """)
            .replace("""
            LEGAL_NAME,
                    employees: [store::FDB] @FirmPerson
                }""", """
            LEGAL_NAME,
                    id: [store::FDB] T_FIRM.ID
                }
                test::Employment: Relational
                {
                    AssociationMapping ( firm: [store::FDB] @FirmPerson, employees: [store::FDB] @FirmPerson )
                }""");

    /** Each object's defects, {@code id@path}, {@code ?} after an id for one that could not be evaluated. A fetch's rows
     *  have no order: the lines are in their texts', and an element of a to-many property is {@code []}, no place. */
    private String defects(String model, String runtime, String root, String tree) {
        String t = "#{" + root + " {" + tree + "}}#";
        String json = Lean.run(model, root + ".all()->graphFetchChecked(" + t + ")->serialize(" + t + ")", runtime, conn)
                .json();
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (Object o : (java.util.List<?>) com.legend.sql.Json.parse(json)) {
            StringBuilder out = new StringBuilder();
            java.util.Map<?, ?> object = (java.util.Map<?, ?>) o;
            out.append(((java.util.Map<?, ?>) object.get("value")).values().iterator().next()).append(':');
            for (Object d : (java.util.List<?>) object.get("defects")) {
                java.util.Map<?, ?> defect = (java.util.Map<?, ?>) d;
                out.append(' ').append(defect.get("id"))
                        .append(((String) defect.get("message")).startsWith("Unable to evaluate") ? "?" : "");
                String sep = "@";
                for (Object n : (java.util.List<?>) defect.get("path")) {
                    java.util.Map<?, ?> hop = (java.util.Map<?, ?>) n;
                    out.append(sep).append(hop.get("propertyName"))
                            .append(hop.get("index") == null ? "" : "[]");
                    sep = ".";
                }
            }
            lines.add(out.append('\n').toString());
        }
        java.util.Collections.sort(lines);
        return String.join("", lines);
    }

    /** A constraint may ask of a to-many property (exists, forAll, size, a filter that reads the object too), and the
     *  objects it so reaches are checked though the query does not fetch them. The answers are legend-engine's. */
    @Test
    void aConstraintsNavigationsAreEvaluatedAndCheckedInTheirTurn() {
        assertEquals("""
                Clean: allSmith notOfClean@employees[] notOfClean@employees[]
                Dupes: named allSmith oneOfItsName notBob@employees[]
                Empty: someAnn staffed oneOfItsName
                MatchThenNone: someAnn allSmith allKnown?
                MissThenNone: someAnn allSmith allKnown
                Mono: someAnn allSmith oneOfItsName allKnown?
                NoneThenMatch: someAnn allSmith allKnown?
                NoneThenMiss: someAnn allSmith allKnown?
                """, defects(REACHED_MODEL, "test::FRT", "test::Firm", "legalName"));
    }

    /** A class met again on the way down is checked only by what is read of it anyway: a firm's other employees by
     *  their names, not by their firm. */
    @Test
    void aClassMetAgainIsCheckedByWhatWasReadOfIt() {
        assertEquals("""
                Ann: named@firm allSmith@firm oneOfItsName@firm notBob@firm.employees[]
                Ann: named@firm allSmith@firm oneOfItsName@firm notBob@firm.employees[]
                Ann: notOfClean allSmith@firm
                Ann: notOfClean allSmith@firm
                Bob: notBob named@firm allSmith@firm oneOfItsName@firm notBob@firm.employees[]
                Cher: someAnn@firm allSmith@firm oneOfItsName@firm allKnown?@firm
                Dan: someAnn@firm allSmith@firm allKnown?@firm
                Dan: someAnn@firm allSmith@firm allKnown?@firm
                Eve: someAnn@firm allSmith@firm allKnown?@firm
                Eve: someAnn@firm allSmith@firm allKnown?@firm
                Fay: someAnn@firm allSmith@firm allKnown?@firm
                Fay: someAnn@firm allSmith@firm allKnown@firm
                Gus: someAnn@firm allSmith@firm allKnown?@firm
                Gus: someAnn@firm allSmith@firm allKnown@firm
                """, defects(REACHED_MODEL, "test::FRT", "test::Person", "firstName"));
    }

    /** An object that is not there is not checked, and what a constraint reads of it is nothing. */
    @Test
    void anAbsentObjectHasNoDefects() {
        String model = NESTED_MODEL.replace("hasName: $this.name != ''", """
                hasName: $this.name != '',
                  firmNamed: $this.firm.legalName != '',
                  streets: $this.firm.addresses->forAll(a|$a.street != '')""");
        assertEquals("""
                Ann: streets hasStreet@firm.addresses[]
                Bob: firmNamed named@firm
                Cid:
                """, defects(model, "test::NRT", "test::Person", "name"));
    }

    /** An object below is checked whichever class declares the property that leads to it. legend-engine goes on only
     *  through the properties the fetched class declares itself, and reports none of these defects below `firm`
     *  (register: checked-below-inherited-property). */
    @Test
    void anObjectBelowAnInheritedPropertyIsChecked() {
        String person = NESTED_MODEL.substring(NESTED_MODEL.indexOf("    test::Person: Relational"),
                NESTED_MODEL.indexOf(")\n###Connection"));
        String model = NESTED_MODEL.replace("###Relational", """
                Class test::Clerk extends test::Person { }
                Class test::Teller extends test::Person [ firmNamed: $this.firm.legalName != '' ] { }
                ###Relational""").replace(person, person + person.replace("test::Person", "test::Clerk")
                        + person.replace("test::Person", "test::Teller"));
        assertEquals("""
                Ann: hasStreet@firm.addresses[]
                Bob: named@firm
                Cid:
                """, defects(model, "test::NRT", "test::Clerk", "name, firm {legalName, addresses {street}}"));
        assertEquals("""
                Ann:
                Bob: firmNamed named@firm
                Cid:
                """, defects(model, "test::NRT", "test::Teller", "name"));
    }

    /** What legend-engine checks in a way of its own is refused, never answered without its defects. */
    @Test
    void aReachNotDoneIsRefusedByName() {
        String shared = REACHED_MODEL.replace("notBob: $this.firstName != 'Bob',",
                "notBob: $this.firstName != 'Bob', twice: $this.firm.employees->exists(e|$e.firm.legalName == 'x'),");
        assertTrue(org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.NotImplementedException.class,
                () -> defects(shared, "test::FRT", "test::Person", "firstName")).getMessage()
                .startsWith("a checked graph fetch reaches 'test::Firm' below an object of a class it is already"));
    }

    /** Elements are asked in their order, and the first that decides does: one that settles the answer, or one the
     *  predicate has no value for. A comparison of an optional value that is not there is false. */
    @Test
    void theFirstElementThatDecidesDoes() {
        String model = REACHED_MODEL.replace(REACHED_MODEL.substring(REACHED_MODEL.indexOf("someAnn:"),
                REACHED_MODEL.indexOf("{ }")), """
                someLong: $this.employees->exists(e|$e.lastName->toOne()->length() > 3),
                  allLong: $this.employees->forAll(e|$e.lastName->toOne()->length() > 3),
                  someAfter: $this.employees->exists(e|$e.lastName > 'Aa'),
                  allAfter: $this.employees->forAll(e|$e.lastName > 'Aa')
                ]
                """).replace("notBob: $this.firstName != 'Bob',", "").replace("notOfClean: $this.firm.legalName != 'Clean'",
                "called: $this.firstName != ''").replace("named: ($this.legalName != 'Dupes') && ($this.id > 0)",
                "named: $this.legalName != ''");
        assertEquals("""
                Clean:
                Dupes:
                Empty: someLong someAfter
                MatchThenNone: allLong? allAfter
                MissThenNone: someLong? allLong allAfter
                Mono: someLong? allLong? someAfter allAfter
                NoneThenMatch: someLong? allLong? allAfter
                NoneThenMiss: someLong? allLong? allAfter
                """, defects(model, "test::FRT", "test::Firm", "legalName"));
    }

    /** A constraint on a property the mapping leaves out is refused over a store, where legend-engine skips it. */
    @Test
    void aConstraintOnAnUnmappedPropertyIsRefused() {
        String said = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.NotImplementedException.class,
                () -> defects(unmappedModel(), "test::RT", "test::Table", "id")).getMessage();
        assertTrue(said.contains("reads 'lost' which is not a stored binding"), said);
    }

    /** Over a model, or a union of them, the property is empty, and the constraint is checked of that. */
    @Test
    void aConstraintOnAnUnmappedPropertyIsCheckedOverAModel() {
        assertEquals("1: kept\n2: kept\n5: kept\n", defects(unmappedModel(), "test::RT", "test::Over", "id"));
        assertEquals("1: kept\n1: kept\n2: kept\n2: kept\n5: kept\n5: kept\n",
                defects(unmappedModel(), "test::RT", "test::Both", "id"));
    }

    private static String unmappedModel() {
        String over = "Class test::Over [ kept: $this.lost->isNotEmpty() ] { id: Integer[1]; lost: String[0..1]; }\n";
        String both = "Class test::Both [ kept: $this.lost->isNotEmpty() ] { id: Integer[1]; lost: String[0..1]; }\n";
        String table = "Class test::Table [ kept: $this.lost->isNotEmpty() ] { id: Integer[1]; lost: String[0..1]; }\n";
        return MODEL.replace("###Relational", over + both + table + "###Relational")
                .replace("sInt: [store::DB] T_EDGE.S_INT\n    }", "sInt: [store::DB] T_EDGE.S_INT\n    }\n"
                        + "    test::Table: Relational { ~mainTable [store::DB] T_EDGE id: [store::DB] T_EDGE.ID }\n"
                        + "    test::Over: Pure { ~src test::Edge id: $src.id }\n"
                        + "    *test::Both[u]: Operation { meta::pure::router::operations"
                        + "::union_OperationSetImplementation_1__SetImplementation_MANY_(a, b) }\n"
                        + "    test::Both[a]: Pure { ~src test::Edge id: $src.id }\n"
                        + "    test::Both[b]: Pure { ~src test::Edge id: $src.id }");
    }

    /** legend-engine's own order: {@code from} between the fetch and its serialize. */
    @Test
    void aFromBeforeTheSerializeIsTheQuerysOwn() {
        fromBeforeTheSerialize("graphFetch", "test::Person");
    }

    @Test
    void aFromBeforeTheSerializeOfACheckedFetchIsTheQuerysOwn() {
        fromBeforeTheSerialize("graphFetchChecked", "meta::pure::dataQuality::Checked<test::Person>");
    }

    /** The answer of {@code fetch} without a {@code from}, whether the {@code from} is written beside it or a let or a
     *  function stands between the two, or between the {@code from} and the serialize. */
    private void fromBeforeTheSerialize(String fetch, String type) {
        String tree = "(#{test::Person {name, firm {legalName}}}#)";
        String all = "test::Person.all()->" + fetch + tree;
        String from = "->from(test::NM, test::NRT)";
        String model = NESTED_MODEL + "###Pure" + function("test::fetched", type, all + from) + function("test::bare", type, all);
        String answer = Lean.run(NESTED_MODEL, all + "->serialize" + tree, "test::NRT", conn).json();
        assertTrue(answer.contains("Good Firm"), answer);
        for (String query : java.util.List.of(all + from + "->serialize" + tree,
                "{|let r = " + all + from + "; $r->serialize" + tree + ";}",
                "{|let r = " + all + "; $r" + from + "->serialize" + tree + ";}",
                "{|let r = " + all + "; $r->serialize" + tree + ";}",
                "test::fetched()->serialize" + tree,
                "test::bare()" + from + "->serialize" + tree)) {
            assertEquals(answer, Lean.run(model, query, "test::NRT", conn).json(), query);
        }
    }

    private static String function(String name, String type, String body) {
        return "\nfunction " + name + "(): " + type + "[*] { " + body + " }";
    }

    /** Of several, the {@code from} nearest the fetch is the fetch's, whatever runtime the query is run with. */
    @Test
    void theNearestFromIsTheFetchs() {
        String model = NESTED_MODEL + """
                ###Mapping
                Mapping test::Firms
                (
                    test::Person: Relational { ~mainTable [store::NDB] T_NFIRM name: [store::NDB] T_NFIRM.LEGAL_NAME }
                )
                ###Runtime
                Runtime test::FirmsRT { mappings: [ test::Firms ]; connections: [ store::NDB: [ environment: store::NConn ] ]; }
                """;
        String tree = "(#{test::Person {name}}#)";
        String firms = "test::Person.all()->sortBy(p|$p.name)->graphFetch" + tree + "->from(test::Firms, test::FirmsRT)";
        for (String query : java.util.List.of(firms + "->serialize" + tree,
                firms + "->from(test::NM, test::NRT)->serialize" + tree,
                firms + "->serialize" + tree + "->from(test::NM, test::NRT)")) {
            Object names = com.legend.sql.Json.parse(Lean.run(model, query, "test::NRT", conn).json());
            assertEquals("[{name=}, {name=Good Firm}]", names.toString(), query);
        }
    }
}
