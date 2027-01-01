// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.MappingResolutionException;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.json.Json;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * AN ASSOCIATION WHOSE CONDITION IS PURE pairs the objects its condition holds of, however each class is mapped: a
 * model join, and a cross-store association for the sets its lines name. Every mapping here is asked for both ends, in
 * the four ways a query can: the end read, filtered on, counted, and fetched as a tree.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class AssociationOverClassesTest {

    private static final String ASSOCIATION =
            "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.fk == $firm.id} }";

    private static final String ON_ZONES =
            "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.home.code == $firm.zone.code} }";

    private static final String PEOPLE = """
            *m::P[p1]: Relational { ~mainTable [m::DB] P1  n: [m::DB] P1.N1, fk: [m::DB] P1.K1 }
            """;

    private static final String FIRMS = """
            *m::F[f1]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, id: [m::DB] F1.K1 }
            """;

    private static final String MODEL = """
            ###Pure
            Class m::P { n: String[1]; fk: Integer[0..1]; area: Integer[0..1]; }
            Class m::F { n: String[1]; id: Integer[0..1]; area: Integer[0..1]; next() { $this.id->toOne() + 10 }: Integer[1]; }
            Class m::Big extends m::F { }
            Class m::Z { n: String[1]; area: Integer[1]; code: Integer[1]; }
            Class m::Row { n: String[1]; k: Integer[0..1]; }
            Association m::A { firm: m::F[0..1]; staff: m::P[*]; }
            Association m::FZ { zone: m::Z[0..1]; firms: m::F[*]; }
            Association m::PZ { home: m::Z[0..1]; people: m::P[*]; }
            function m::p1(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.P1}# }
            function m::f1(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.F1}# }
            function m::f2(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{m::DB.F2}# }
            ###Relational
            Database m::DB
            (
              Table P1 (ID INTEGER PRIMARY KEY, N1 VARCHAR(10), K1 INTEGER, Z1 INTEGER)
              Table P2 (ID INTEGER PRIMARY KEY, N2 VARCHAR(10), K2 INTEGER, Z2 INTEGER)
              Table F1 (ID INTEGER PRIMARY KEY, N1 VARCHAR(10), K1 INTEGER, Z1 INTEGER)
              Table F2 (ID INTEGER PRIMARY KEY, N2 VARCHAR(10), K2 INTEGER, Z2 INTEGER)
              Table F3 (ID INTEGER PRIMARY KEY, N3 VARCHAR(10), K1 INTEGER)
              Table P3 (ID INTEGER PRIMARY KEY, N3 VARCHAR(10), Z3 INTEGER, P3_ZONE_CODE INTEGER)
              Table ZONE (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), CODE INTEGER)
              Join P_ZONE (P1.Z1 = ZONE.ID)
              Join P3_ZONE (P3.Z3 = ZONE.ID)
              Join F_ZONE (F1.Z1 = ZONE.ID)
            )
            ###Mapping
            Mapping m::M
            (
              *m::P[p1]: Relational { ~mainTable [m::DB] P1  n: [m::DB] P1.N1, fk: [m::DB] P1.K1 }
              *m::F[f1]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, id: [m::DB] F1.K1 }
              m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.fk == $firm.id} }
            )
            ###Connection
            RelationalDatabaseConnection m::Conn { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c: m::Conn ] ]; }
            """;

    /** Each table's rows: a key, a name that says its table and its row, and what the other columns hold. */
    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "P1", List.of(Fixture.cells(1, "P1a", 10, 1), Fixture.cells(2, "P1b", 20, 2), Fixture.cells(3, "P1c", 20, 2),
                    Fixture.cells(4, "P1d", 99, 9), Fixture.cells(5, "P1e", null, null)),
            "P2", List.of(Fixture.cells(1, "P2a", 11, 1), Fixture.cells(2, "P2b", 20, 2)),
            "P3", List.of(Fixture.cells(1, "P3a", 1, 20)),
            "F1", List.of(Fixture.cells(1, "F1a", 10, 1), Fixture.cells(2, "F1b", 20, 2), Fixture.cells(3, "F1c", 30, 3),
                    Fixture.cells(4, "F1d", null, null)),
            "F2", List.of(Fixture.cells(1, "F2a", 11, 1), Fixture.cells(2, "F2b", 99, 9)),
            "F3", List.of(Fixture.cells(1, "F3a", 10), Fixture.cells(2, "F3b", 40)),
            "ZONE", List.of(Fixture.cells(1, "Z1", 10), Fixture.cells(2, "Z2", 20), Fixture.cells(3, "Z3", 77)));

    private Sessions.Session c;

    @BeforeEach
    void rows() {
        c = LaneFloor.backend().openSession();
        load(MODEL, ROWS);
    }

    private void load(String model, Map<String, List<List<String>>> rows) {
        try (Fixture st = Fixture.on(c)) {
            st.seed(Compiler.parseModel(model).elements(), rows);
        }
    }

    @AfterEach
    void close() {
        c.close();
    }

    @Test
    void ofTwoTablesTheRowsWhoseKeysAreEqual() throws Exception {
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b");
        pairs("", "P1", "F1", pairs);
        pairs(crossStore("fk", "id", "p1 f1"), "P1", "F1", pairs);
        pairs("m::A: ModelJoin { {firm, staff | $staff.fk->in([10, 20]) && $firm.id == $staff.fk && ($firm.id > 10)} }",
                "P1", "F1", List.of("P1b F1b", "P1c F1b"));
        pairs("m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $firm.next() == $staff.fk} }", "P1", "F1",
                List.of("P1b F1a", "P1c F1a"));
    }

    /** The sets of a class read one property from columns of their own names. */
    @Test
    void ofASetTheColumnsItMapsThePropertyTo() throws Exception {
        String second = "*m::F[f2]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, id: [m::DB] F2.K2 }\n";
        String both = PEOPLE + FIRMS.replace("*", "") + second;
        pairs(both + ASSOCIATION, "P1", "F2", List.of("P1d F2b"));
        String union = both.replace("*m::F", "m::F") + union("m::F", "f1", "f2");
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b", "P1d F2b");
        pairs(union + ASSOCIATION, "P1", "F1 F2", pairs);
        pairs(union + crossStore("fk", "id", "p1 f1", "p1 f2"), "P1", "F1 F2", pairs);
        String owners = PEOPLE.replace("*", "")
                + "m::P[p2]: Relational { ~mainTable [m::DB] P2  n: [m::DB] P2.N2, fk: [m::DB] P2.K2 }\n"
                + union("m::P", "p1", "p2");
        pairs(owners + FIRMS + ASSOCIATION, "P1 P2", "F1", List.of("P1a F1a", "P1b F1b", "P1c F1b", "P2b F1b"));
        pairs(owners + union.substring(PEOPLE.length()) + ASSOCIATION, "P1 P2", "F1 F2",
                List.of("P1a F1a", "P1b F1b", "P1c F1b", "P1d F2b", "P2a F2a", "P2b F1b"));
    }

    /** An object of a set that no line of a cross-store association names goes with none. */
    @Test
    void ofAUnionTheSetsTheLinesName() throws Exception {
        String union = PEOPLE + FIRMS.replace("*", "") + """
                m::F[f2]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, id: [m::DB] F2.K2 }
                m::F[f3]: Relational { ~mainTable [m::DB] F3  n: [m::DB] F3.N3, id: [m::DB] F3.K1 }
                """;
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b");
        pairs(union + union("m::F", "f1", "f2") + crossStore("fk", "id", "p1 f1"), "P1", "F1 F2", pairs);
        pairs(union + union("m::F", "f1", "f3") + crossStore("fk", "id", "p1 f1"), "P1", "F1 F3", pairs);
    }

    /** Its function is one condition for every set its lines name: that of a line which is each other line's there. */
    @Test
    void ofLinesInTwoPropertiesTheOneConditionThatIsBoth() throws Exception {
        String firms = PEOPLE + """
                m::F[f1]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, id: [m::DB] F1.K1, area: [m::DB] F1.K1 }
                m::F[f2]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, id: [m::DB] F2.K2, area: [m::DB] F2.Z2 }
                """ + union("m::F", "f1", "f2");
        String id = "firm[p1, f1]: $this.fk == $that.id";
        String area = "firm[p1, f2]: $this.fk == $that.area";
        String query = "m::P.all()->project(~[n: x|$x.n, to: x|$x.firm.n])";
        for (String lines : List.of(id + ", " + area, area + ", " + id)) {
            assertEquals(List.of("P1a F1a", "P1b F1b", "P1c F1b", "P1d null", "P1e null"), asked(firms
                    + "m::A: XStore { " + lines + " }", query, AssociationOverClassesTest::cells), lines);
            assertEquals("association 'm::A' is not mapped in mapping 'm::M' (XStore association 'm::A' has"
                    + " direction-specific conditions; a single shared predicate is required for now (mapping=m::M))",
                    refused(firms.replace("area: [m::DB] F1.K1", "area: [m::DB] F1.Z1") + "m::A: XStore { " + lines + " }",
                            query), lines);
        }
    }

    /** A set that extends one a line names has the line too, over its own columns. */
    @Test
    void ofLinesThatDifferInASetThatExtendsTheirsARefusal() {
        String firms = PEOPLE + """
                m::F[f1]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, id: [m::DB] F1.K1, area: [m::DB] F1.K1 }
                *m::F[f1x] extends [f1]: Relational { ~mainTable [m::DB] F1  area: [m::DB] F1.Z1 }
                """;
        String id = "firm[p1, f1]: $this.fk == $that.id";
        String area = "staff[f1, p1]: $this.area == $that.fk";
        for (String lines : List.of(id + ", " + area, area + ", " + id)) {
            assertEquals("association 'm::A' is not mapped in mapping 'm::M' (XStore association 'm::A' has"
                    + " direction-specific conditions; a single shared predicate is required for now (mapping=m::M))",
                    refused(firms + "m::A: XStore { " + lines + " }",
                            "m::F.all()->project(~[n: x|$x.n, to: x|$x.staff.n])"), lines);
        }
    }

    @Test
    void ofLinesBetweenSomeOfTheSetsOfTwoUnionsARefusal() {
        String unions = PEOPLE.replace("*", "") + FIRMS.replace("*", "") + """
                m::P[p2]: Relational { ~mainTable [m::DB] P2  n: [m::DB] P2.N2, fk: [m::DB] P2.K2 }
                m::F[f2]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, id: [m::DB] F2.K2 }
                """ + union("m::P", "p1", "p2") + union("m::F", "f1", "f2") + crossStore("fk", "id", "p1 f1", "p1 f2", "p2 f1");
        String some = "': lines that link some of the sets of two unions and not others are not supported yet";
        String ofPeople = "property 'firm' of class 'm::P' leads from the set 'p1' to 'f1', 'f2', 'uF' and from the set"
                + " 'p2' to 'f1" + some;
        assertEquals(ofPeople, refused(unions, "m::P.all()->project(~[to: x|$x.firm.n])"));
        assertEquals(ofPeople, refused(unions, "m::P.all()->filter(x|$x.firm->exists(y|$y.n == 'F2a'))->project(~[n: x|$x.n])"));
        assertEquals("property 'staff' of class 'm::F' leads from the set 'f1' to 'p1', 'p2', 'uP' and from the set"
                + " 'f2' to 'p1" + some, refused(unions, "m::F.all()->project(~[to: x|$x.staff.n])"));
    }

    @Test
    void ofSetsWhoseOwnPropertyIsOfTwoTypesARefusal() {
        String sets = PEOPLE + """
                m::F[f1]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, +k: Integer[0..1]: [m::DB] F1.K1 }
                m::F[f2]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, +k: String[1]: [m::DB] F2.N2 }
                """ + union("m::F", "f1", "f2");
        assertEquals("property 'k' of 'm::F' is not supported: the sets of a union map it as values of different types,"
                + " 'Integer' and 'String'", refused(sets
                + "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.fk == $firm.k} }",
                "m::P.all()->project(~[to: x|$x.firm.n])"));
    }

    private String refused(String mapping, String query) {
        return assertThrows(RuntimeException.class, () -> asked(mapping, query, AssociationOverClassesTest::cells))
                .getMessage();
    }

    @Test
    void ofAClassMappedFromAnotherWhatItsLinesGive() throws Exception {
        pairs(PEOPLE + """
                *m::Row[r]: Relational { ~mainTable [m::DB] F1  n: [m::DB] F1.N1, k: [m::DB] F1.K1 }
                *m::F[f]: Pure { ~src m::Row  n: $src.n, id: $src.k }
                """ + ASSOCIATION, "P1", "F1", List.of("P1a F1a", "P1b F1b", "P1c F1b"));
    }

    /** A property that a set maps for itself alone is one of its objects' for the condition. */
    @Test
    void ofASetsOwnPropertyWhatItMapsItTo() throws Exception {
        String functions = """
                *m::P[p1]: Relation { ~func m::p1():Relation<Any>[1] n: N1, +k: Integer[0..1]: K1 }
                m::F[f1]: Relation { ~func m::f1():Relation<Any>[1] n: N1, +k: Integer[0..1]: K1 }
                m::F[f2]: Relation { ~func m::f2():Relation<Any>[1] n: N2, +k: Integer[0..1]: K2 }
                """;
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b");
        String join = "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.k == $firm.k} }";
        pairs(functions.replace("m::F[f1]", "*m::F[f1]") + join, "P1", "F1", pairs);
        pairs(functions + union("m::F", "f1", "f2") + join, "P1", "F1 F2",
                List.of("P1a F1a", "P1b F1b", "P1c F1b", "P1d F2b"));
        pairs(functions + union("m::F", "f1", "f2") + crossStore("k", "k", "p1 f1"), "P1", "F1 F2", pairs);
        pairs((PEOPLE + FIRMS).replace("fk:", "+k: Integer[0..1]:").replace("id:", "+k: Integer[0..1]:")
                + "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.k == $firm.k && ($firm.k > 10)} }",
                "P1", "F1", List.of("P1b F1b", "P1c F1b"));
    }

    /** A value of a table that a set joins to its own is the set's as a column of its own is. */
    @Test
    void ofASetThatTakesTheKeyFromATableItJoinsThatTablesColumn() throws Exception {
        String people = PEOPLE.replace("P1.K1", "@P_ZONE | ZONE.CODE");
        String firms = FIRMS.replace("F1.K1", "@F_ZONE | ZONE.CODE");
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b");
        for (String sets : List.of(people + FIRMS, PEOPLE + firms, people + firms)) {
            pairs(sets + ASSOCIATION, "P1", "F1", pairs);
            pairs(sets + crossStore("fk", "id", "p1 f1"), "P1", "F1", pairs);
        }
        pairs((people + firms).replace("fk:", "+k: Integer[0..1]:").replace("id:", "+k: Integer[0..1]:")
                + "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | $staff.k == $firm.k} }", "P1", "F1", pairs);
        pairs(people.replace("*", "") + "m::P[p2]: Relational { ~mainTable [m::DB] P2  n: [m::DB] P2.N2, fk: [m::DB] P2.K2 }\n"
                + union("m::P", "p1", "p2") + firms + ASSOCIATION, "P1 P2", "F1",
                List.of("P1a F1a", "P1b F1b", "P1c F1b", "P2b F1b"));
    }

    /** A condition that reads on through an end of its own is answered on either side of it. */
    @Test
    void ofWhatIsReadThroughAnotherAssociation() throws Exception {
        String zones = (PEOPLE + FIRMS).replace("fk: [m::DB] P1.K1", "fk: [m::DB] P1.K1, area: [m::DB] P1.Z1")
                .replace("id: [m::DB] F1.K1", "id: [m::DB] F1.K1, area: [m::DB] F1.Z1") + """
                *m::Z[z]: Relational { ~mainTable [m::DB] ZONE  n: [m::DB] ZONE.NAME, area: [m::DB] ZONE.ID, code: [m::DB] ZONE.CODE }
                m::FZ: ModelJoin { {zone: m::Z[1], firms: m::F[1] | $firms.area == $zone.area} }
                m::PZ: ModelJoin { {home: m::Z[1], people: m::P[1] | $people.area == $home.area} }
                """;
        String joined = zones.replace("P1.Z1", "@P_ZONE | ZONE.ID").replace("F1.Z1", "@F_ZONE | ZONE.ID");
        assertEquals(List.of("P1a Z1 F1a", "P1b Z2 F1b", "P1c Z2 F1b", "P1d null null", "P1e null null"),
                asked(zones + ON_ZONES, "m::P.all()->project(~[n: x|$x.n, at: x|$x.home.n, to: x|$x.firm.n])",
                        AssociationOverClassesTest::cells));
        assertEquals(List.of("F1a P1a Z1", "F1b P1b Z2", "F1b P1c Z2", "null P1d null", "null P1e null"),
                asked(joined + ON_ZONES, "m::P.all()->project(~[to: x|$x.firm.n, n: x|$x.n, at: x|$x.home.n])",
                        AssociationOverClassesTest::cells));
        List<String> pairs = List.of("P1a F1a", "P1b F1b", "P1c F1b");
        for (String condition : List.of("$staff.fk == $firm.zone.code", "$staff.home.code == $firm.id",
                "$staff.home.code == $firm.zone.code", "joined")) {
            String mapping = condition.equals("joined") ? joined + ON_ZONES
                    : zones + "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | " + condition + "} }";
            assertEquals(read("P1", pairs, true), asked(mapping, "m::P.all()->project(~[n: x|$x.n, to: x|$x.firm.n])",
                    AssociationOverClassesTest::cells), condition);
            assertEquals(read("F1", pairs, false), asked(mapping,
                    "m::F.all()->project(~[n: x|$x.n, to: x|$x.staff.n])", AssociationOverClassesTest::cells), condition);
            assertEquals(fetched("P1", pairs, true), asked(mapping, fetch("m::P", "firm"), row -> tree(row, "firm")),
                    condition);
            assertEquals(fetched("F1", pairs, false), asked(mapping, fetch("m::F", "staff"), row -> tree(row, "staff")),
                    condition);
        }
    }

    /** What a condition reads of a dated object is that object as it is at the owner's date. */
    @Test
    void ofADatedObjectWhatItIsAtTheOwnersDate() throws Exception {
        String model = """
                ###Pure
                Class <<temporal.businesstemporal>> m::Order { n: String[1]; key: Integer[1]; }
                Class <<temporal.businesstemporal>> m::Parcel { n: String[1]; id: Integer[1]; }
                Class <<temporal.businesstemporal>> m::Label { code: Integer[1]; on: Integer[1]; }
                Association m::OP { order: m::Order[0..1]; parcels: m::Parcel[*]; }
                Association m::PL { parcel: m::Parcel[0..1]; label: m::Label[0..1]; }
                ###Relational
                Database m::DB
                (
                  Table ORD (milestoning(business(BUS_FROM = BEGINS, BUS_THRU = ENDS))
                    ID INTEGER PRIMARY KEY, N VARCHAR(10), K INTEGER, BEGINS DATE, ENDS DATE)
                  Table PARCEL (milestoning(business(BUS_FROM = BEGINS, BUS_THRU = ENDS))
                    ID INTEGER PRIMARY KEY, N VARCHAR(10), BEGINS DATE, ENDS DATE)
                  Table LABEL (milestoning(business(BUS_FROM = BEGINS, BUS_THRU = ENDS))
                    ID INTEGER PRIMARY KEY, CODE INTEGER, P INTEGER, BEGINS DATE, ENDS DATE)
                )
                ###Mapping
                Mapping m::M
                (
                  *m::Order[o]: Relational { ~mainTable [m::DB] ORD  n: [m::DB] ORD.N, key: [m::DB] ORD.K }
                  *m::Parcel[p]: Relational { ~mainTable [m::DB] PARCEL  n: [m::DB] PARCEL.N, id: [m::DB] PARCEL.ID }
                  *m::Label[l]: Relational { ~mainTable [m::DB] LABEL  code: [m::DB] LABEL.CODE, on: [m::DB] LABEL.P }
                  m::PL: ModelJoin { {parcel: m::Parcel[1], label: m::Label[1] | $label.on == $parcel.id} }
                  m::OP: ModelJoin { {order: m::Order[1], parcels: m::Parcel[1] | $order.key == $parcels.label.code} }
                )
                """ + MODEL.substring(MODEL.indexOf("###Connection"));
        load(model, Map.of(
                "ORD", List.of(Fixture.cells(1, "Oa", 10, "2020-01-01", "9999-12-31"),
                        Fixture.cells(2, "Ob", 20, "2020-01-01", "9999-12-31")),
                "PARCEL", List.of(Fixture.cells(1, "Pa", "2020-01-01", "9999-12-31")),
                "LABEL", List.of(Fixture.cells(1, 10, 1, "2020-01-01", "2024-01-01"),
                        Fixture.cells(2, 20, 1, "2024-01-01", "9999-12-31"))));
        for (String[] at : new String[][] {{"%2023-07-01", "[Oa Pa, Ob null]"}, {"%2024-07-01", "[Oa null, Ob Pa]"}}) {
            assertEquals(at[1], String.valueOf(new TreeSet<>(Lean.run(model, "|m::Order.all(" + at[0]
                    + ")->project(~[n: x|$x.n, to: x|$x.parcels(" + at[0] + ").n])", "m::RT", c).rows().stream()
                    .map(AssociationOverClassesTest::cells).toList())), at[0]);
        }
    }

    @Test
    void aConditionThatReadsItsOwnAssociationIsRefusedByName() {
        String own = "the condition that maps association 'm::A' in mapping 'm::M' reads through that association itself";
        String zones = PEOPLE + FIRMS + """
                *m::Z[z]: Relational { ~mainTable [m::DB] ZONE  n: [m::DB] ZONE.NAME, area: [m::DB] ZONE.ID, code: [m::DB] ZONE.CODE }
                m::PZ: ModelJoin { {home: m::Z[1], people: m::P[1] | $people.firm.id == $home.code} }
                """;
        for (String[] each : new String[][] {{"$staff.firm.id == $firm.id", own},
                {"$staff.home.code == $firm.id", own + ", by the conditions of 'm::PZ'"}}) {
            assertEquals(each[1], assertThrows(MappingResolutionException.class, () -> asked(zones
                    + "m::A: ModelJoin { {firm: m::F[1], staff: m::P[1] | " + each[0] + "} }",
                    "m::P.all()->project(~[to: x|$x.firm.n])", AssociationOverClassesTest::cells)).getMessage());
        }
    }

    /** {@code P3_ZONE_CODE} is a column of the set's own table, and what the joined table's {@code CODE} is named. */
    @Test
    void aJoinedColumnThatHasAnotherColumnsNameIsRefusedByName() {
        String refused = assertThrows(NotImplementedException.class, () -> asked("*m::P[p]: Relational { ~mainTable"
                + " [m::DB] P3  n: [m::DB] P3.N3, fk: [m::DB] @P3_ZONE | ZONE.CODE }\n" + FIRMS + ASSOCIATION,
                "m::P.all()->project(~[to: x|$x.firm.n])", AssociationOverClassesTest::cells)).getMessage();
        assertEquals("an association's condition reads a value of 'm::P' that its set takes from the table join 'P3_ZONE'"
                + " leads to, one of whose columns another of the set's could be named as: not supported yet", refused);
    }

    @Test
    void aLineOfASetThatIsNotTheEndsIsRefusedByName() {
        String big = "*m::Big[big]: Relational { ~mainTable [m::DB] F2  n: [m::DB] F2.N2, id: [m::DB] F2.K2 }\n";
        String refused = String.valueOf(assertThrows(MappingResolutionException.class, () -> asked(
                PEOPLE + FIRMS + big + crossStore("fk", "id", "p1 big"), "m::P.all()->project(~[to: x|$x.firm.n])",
                AssociationOverClassesTest::cells)).getMessage());
        assertTrue(refused.contains("names the set 'big' for its end of class 'm::F', which is no set of that class"),
                refused);
    }

    // ---- what a mapping is asked, and what the pairs say of it --------------------------------------------------

    private static String union(String cls, String... sets) {
        return "*" + cls + "[u" + cls.substring(3) + "]: Operation { meta::pure::router::operations::"
                + "union_OperationSetImplementation_1__SetImplementation_MANY_(" + String.join(", ", sets) + ") }\n";
    }

    /** The lines of a cross-store association between each two {@code sets}, a person's and a firm's. */
    private static String crossStore(String ofPerson, String ofFirm, String... sets) {
        List<String> lines = new ArrayList<>();
        for (String two : sets) {
            String[] set = two.split(" ");
            lines.add("firm[" + set[0] + ", " + set[1] + "]: $this." + ofPerson + " == $that." + ofFirm);
            lines.add("staff[" + set[1] + ", " + set[0] + "]: $this." + ofFirm + " == $that." + ofPerson);
        }
        return "m::A: XStore { " + String.join(", ", lines) + " }";
    }

    /** That {@code mapping}, over the {@code people} and the {@code firms} of these tables, gives {@code pairs}: each a
     *  person and a firm. */
    private void pairs(String mapping, String people, String firms, List<String> pairs) throws Exception {
        for (boolean ofPeople : List.of(true, false)) {
            String cls = ofPeople ? "m::P" : "m::F";
            String end = ofPeople ? "firm" : "staff";
            String tables = ofPeople ? people : firms;
            String all = cls + ".all()";
            List<String> with = names(tables).stream().filter(n -> !of(n, pairs, ofPeople).isEmpty()).toList();
            assertEquals(read(tables, pairs, ofPeople), asked(mapping,
                    all + "->project(~[n: x|$x.n, to: x|$x." + end + ".n])", AssociationOverClassesTest::cells), mapping);
            assertEquals(new ArrayList<>(with), asked(mapping, all + "->filter(x|$x." + end
                    + "->exists(y|$y.n != ''))->project(~[n: x|$x.n])", AssociationOverClassesTest::cells), mapping);
            assertEquals(names(tables).stream().map(n -> n + " " + of(n, pairs, ofPeople).size()).toList(), asked(mapping,
                    all + "->project(~[n: x|$x.n, to: x|$x." + end + "->count()])", AssociationOverClassesTest::cells),
                    mapping);
            assertEquals(fetched(tables, pairs, ofPeople), asked(mapping, fetch(cls, end), row -> tree(row, end)),
                    mapping);
        }
    }

    private static List<String> names(String tables) {
        return List.of(tables.split(" ")).stream().flatMap(table -> ROWS.get(table).stream().map(row -> row.get(1)))
                .toList();
    }

    private static List<String> of(String name, List<String> pairs, boolean person) {
        return pairs.stream().map(pair -> pair.split(" ")).filter(pair -> pair[person ? 0 : 1].equals(name))
                .map(pair -> pair[person ? 1 : 0]).toList();
    }

    /** Each object beside each one it goes with, once with none where there is none. */
    private static List<String> read(String tables, List<String> pairs, boolean ofPeople) {
        return names(tables).stream().flatMap(n -> of(n, pairs, ofPeople).isEmpty() ? java.util.stream.Stream.of(
                n + " null") : of(n, pairs, ofPeople).stream().map(to -> n + " " + to)).toList();
    }

    private static List<String> fetched(String tables, List<String> pairs, boolean ofPeople) {
        return names(tables).stream().map(n -> n + " " + of(n, pairs, ofPeople)).toList();
    }

    private static String fetch(String cls, String end) {
        String tree = "#{" + cls + "{n, " + end + "{n}}}#";
        return cls + ".all()->graphFetch(" + tree + ")->serialize(" + tree + ")";
    }

    /** What {@code query} answers over {@code mapping}, the model's own where it is empty, each row as {@code said}. */
    private List<String> asked(String mapping, String query, Function<List<Object>, String> said) throws Exception {
        String own = PEOPLE.strip() + "\n  " + FIRMS.strip() + "\n  " + ASSOCIATION;
        assertTrue(MODEL.contains(own));
        String model = mapping.isEmpty() ? MODEL : MODEL.replace(mapping.startsWith("m::A") ? ASSOCIATION : own, mapping);
        return new ArrayList<>(new TreeSet<>(Lean.run(model, "|" + query, "m::RT", c).rows().stream().map(said).toList()));
    }

    private static String cells(List<Object> row) {
        return String.join(" ", row.stream().map(String::valueOf).toList());
    }

    private static String tree(List<Object> row, String end) {
        Json.Obj object = Json.parseObject(String.valueOf(row.get(0)));
        Json.Node to = object.fields().get(end);
        List<Json.Node> each = to instanceof Json.Arr many ? many.items() : to instanceof Json.Obj ? List.of(to) : List.of();
        return object.getString("n") + " " + new TreeSet<>(each.stream().map(o -> ((Json.Obj) o).getString("n")).toList());
    }
}
