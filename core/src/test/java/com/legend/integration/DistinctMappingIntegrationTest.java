// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A {@code ~distinct} set is distinct by the values its lines compute (legend-engine 4.145.0's answers). */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class DistinctMappingIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Enum d::Kind { STAFF, OTHER }
            Class d::Person { id: Integer[1]; name: String[0..1]; }
            Class d::Plain { id: Integer[1]; name: String[0..1]; }
            Class d::Coded { id: Integer[1]; kind: d::Kind[0..1]; }
            Class d::Joined { name: String[0..1]; firm: String[0..1]; }
            Class d::Host { id: Integer[1]; inner: d::Inner[0..1]; }
            Class d::Inner { name: String[0..1]; }
            Class d::HostOfAnOtherwise { name: String[0..1]; works: d::Firm[0..1]; }
            Class d::HostOfAJoin { name: String[0..1]; inner: d::Inner[0..1]; }
            Class d::Firm { fid: Integer[1]; firmName: String[0..1]; }
            Class d::Worker { name: String[0..1]; firm: d::Firm[0..1]; }
            Class d::ThroughAJoin { name: String[0..1]; }
            Class d::Kept { name: String[0..1]; }
            Class d::Summed { name: String[0..1]; total: Integer[0..1]; }
            Class d::KeptPlain { name: String[0..1]; }
            Class d::KeptJoined { name: String[0..1]; firm: String[0..1]; }
            Class d::Site { sid: Integer[1]; }
            Class d::Routed { name: String[0..1]; sites: d::Site[*]; }
            Class d::Inlined { name: String[0..1]; inner: d::Inner[0..1]; }
            Class <<temporal.businesstemporal>> d::Dated { kind: String[0..1]; total: Integer[0..1]; }
            Association d::Employs { boss: d::Firm[0..1]; staff: d::Person[*]; }

            ###Relational
            Database d::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, GRP INTEGER, KIND VARCHAR(5), FIRM INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table DATED ( milestoning( business(BUS_FROM = FROM_Z, BUS_THRU = THRU_Z) )
                ID INTEGER PRIMARY KEY, KIND VARCHAR(5), V INTEGER, FROM_Z DATE, THRU_Z DATE )
              Join PF(PERSON.FIRM = FIRM.ID)
              Join PI(PERSON.ID = FIRM.ID)
              Filter Bolt(FIRM.NAME = 'Bolt')
              Filter Low(PERSON.ID < 3)
            )

            ###Mapping
            Mapping d::Base
            (
              d::Inner[in2]: Relational { ~mainTable [d::DB]PERSON
                name: case(greaterThan([d::DB]@PF | [d::DB]PERSON.ID, 2), 'late', 'early') }
            )
            Mapping d::M
            (
              include mapping d::Base
              *d::Person: Relational { ~distinct ~mainTable [d::DB]PERSON id: [d::DB]PERSON.GRP,
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other') }
              *d::Plain: Relational { ~distinct ~mainTable [d::DB]PERSON id: [d::DB]PERSON.GRP,
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other') }
              *d::Coded: Relational { ~distinct ~mainTable [d::DB]PERSON id: [d::DB]PERSON.GRP,
                kind: EnumerationMapping K: [d::DB]PERSON.KIND }
              *d::Joined: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other'), firm: [d::DB]@PF | [d::DB]FIRM.NAME }
              *d::Host: Relational { ~distinct ~mainTable [d::DB]PERSON id: [d::DB]PERSON.GRP,
                inner ( name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other') ) }
              *d::Firm: Relational { ~mainTable [d::DB]FIRM fid: [d::DB]FIRM.ID, firmName: [d::DB]FIRM.NAME }
              *d::Worker: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other'), firm: [d::DB]@PF }
              *d::Dated: Relational { ~distinct ~mainTable [d::DB]DATED
                kind: case(equal([d::DB]DATED.KIND, 'E'), 'staff', 'other'), total: [d::DB]DATED.V }
              *d::ThroughAJoin: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), [d::DB]@PF | [d::DB]FIRM.NAME, 'x') }
              *d::Kept: Relational { ~filter [d::DB]@PF | [d::DB]Bolt ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other') }
              *d::Summed: Relational { ~distinct ~groupBy([d::DB]PERSON.KIND) ~mainTable [d::DB]PERSON
                name: [d::DB]PERSON.KIND, total: sum([d::DB]@PF | [d::DB]FIRM.ID) }
              *d::KeptPlain: Relational { ~filter [d::DB]@PF | [d::DB]Bolt ~distinct ~mainTable [d::DB]PERSON
                name: [d::DB]PERSON.KIND }
              *d::KeptJoined: Relational { ~filter [d::DB]@PF | [d::DB]Bolt ~distinct ~mainTable [d::DB]PERSON
                name: [d::DB]PERSON.KIND, firm: [d::DB]@PF | [d::DB]FIRM.NAME }
              *d::Site: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(s1, s2) }
              d::Site[s1]: Relational { ~mainTable [d::DB]FIRM sid: [d::DB]FIRM.ID }
              d::Site[s2]: Relational { ~mainTable [d::DB]FIRM sid: [d::DB]FIRM.ID }
              *d::Routed: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other'), sites[s1]: [d::DB]@PF, sites[s2]: [d::DB]@PI }
              *d::HostOfAnOtherwise: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other'),
                works ( firmName: concat('g', [d::DB]PERSON.KIND) ) Otherwise ([d_Firm]: [d::DB]@PF) }
              *d::HostOfAJoin: Relational { ~distinct ~mainTable [d::DB]PERSON
                name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other'), inner ( name: [d::DB]@PF | [d::DB]FIRM.NAME ) }
              *d::Inlined: Relational { ~distinct ~mainTable [d::DB]PERSON name: concat([d::DB]PERSON.KIND, 'x'), inner() Inline[in1] }
              d::Inner[in1]: Relational { ~mainTable [d::DB]PERSON name: [d::DB]PERSON.KIND }
              d::Kind: EnumerationMapping K { STAFF: ['E', 'EX'], OTHER: ['C', 'D'] }
              d::Employs: Relational { AssociationMapping ( boss: [d::DB]@PF, staff: [d::DB]@PF ) }
            )

            ###Connection
            RelationalDatabaseConnection d::Conn { store: d::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime d::RT { mappings: [ d::M ]; connections: [ d::DB: [ c: d::Conn ] ]; }
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "PERSON", List.of(List.of("1", "100", "E", "1"), List.of("2", "100", "EX", "1"),
                    Arrays.asList("3", "300", null, "2"), List.of("4", "300", "C", "2"),
                    Arrays.asList("5", "300", "D", null), List.of("6", "300", "C", "3")),
            "FIRM", List.of(List.of("1", "Acme"), List.of("2", "Bolt"), List.of("3", "Bolt")),
            "DATED", List.of(List.of("1", "E", "1", "2024-01-01", "2024-02-01"),
                    List.of("2", "E", "1", "2024-01-01", "9999-12-31"),
                    List.of("3", "C", "4", "2024-02-01", "9999-12-31"),
                    List.of("4", "D", "4", "2024-03-01", "9999-12-31")));

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture s = Fixture.on(connection)) {
            s.seed(com.legend.Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    /** The rows {@code query} answers, in no order. */
    private String answer(String filter, String query) {
        return rows(MODEL.replace("*d::Plain: Relational {", "*d::Plain: Relational { " + filter), query);
    }

    private String rows(String model, String query) {
        return Lean.run(model, query, "d::RT", connection).rows().stream().map(String::valueOf).sorted().toList().toString();
    }

    private String answer(String query) {
        return answer("", query);
    }

    @Test
    @DisplayName("two rows that compute one value are one row, a query that reads one property of it notwithstanding")
    void byTheComputedValue() {
        assertEquals("[[100, other], [100, staff], [300, other]]",
                answer("d::Plain.all()->project(~[id: x|$x.id, name: x|$x.name])"));
        assertEquals("[[other], [other], [staff]]", answer("d::Plain.all()->project(~[name: x|$x.name])"));
        assertEquals("[[100], [100], [300]]", answer("d::Plain.all()->project(~[id: x|$x.id])"));
        assertEquals("[[300]]", answer("d::Plain.all()->filter(x|$x.id == 300)->project(~[id: x|$x.id])"));
        assertEquals("[[100, other], [100, staff]]", answer("~filter [d::DB]Low",
                "d::Plain.all()->project(~[id: x|$x.id, name: x|$x.name])"));
    }

    @Test
    @DisplayName("an embedded or inlined line's value counts too; legend-engine cannot run a query that reads one")
    void byAnEmbeddedLinesValue() {
        assertEquals("[[100, other], [100, staff], [300, other]]",
                answer("d::Host.all()->project(~[id: x|$x.id, name: x|$x.inner.name])"));
        assertEquals("[[Cx], [Dx], [EXx], [Ex], [x]]", answer("d::Inlined.all()->project(~[name: x|$x.name])"));
        assertEquals("[[Cx, C], [Dx, D], [EXx, EX], [Ex, E], [x, null]]",
                answer("d::Inlined.all()->project(~[name: x|$x.name, k: x|$x.inner.name])"));
    }

    /** The value names another table's column at the end of a join its owner's line takes: FIRM, where the join ends, has a
     *  column of the name. */
    @Test
    @DisplayName("a set of an included mapping is inlined with its value through a join")
    void byAnIncludedSetsValueThroughAJoin() {
        String included = MODEL.replace("name: concat([d::DB]PERSON.KIND, 'x'), inner() Inline[in1]",
                "name: [d::DB]@PF | [d::DB]FIRM.NAME, inner() Inline[in2]");
        String query = "d::Inlined.all()->project(~[name: x|$x.name, k: x|$x.inner.name])";
        assertEquals("[[Acme, early], [Bolt, early], [Bolt, late], [null, early]]", rows(included, query));
        assertEquals("[[Acme, early], [Acme, early], [Bolt, early], [Bolt, early], [Bolt, late], [null, early]]",
                rows(included.replace("*d::Inlined: Relational { ~distinct", "*d::Inlined: Relational {"), query));
    }

    /** Legend-engine answers two rows, other and staff, and cannot run the second query (register
     *  distinct-embedded-line). */
    @Test
    @DisplayName("a join inside an embedded mapping counts by its key")
    void byAnEmbeddedLinesJoin() {
        assertEquals("[[other], [other], [other], [other], [staff]]",
                answer("d::HostOfAJoin.all()->project(~[name: x|$x.name])"));
        assertEquals("[[other, Acme], [other, Bolt], [other, Bolt], [other, null], [staff, Acme]]",
                answer("d::HostOfAJoin.all()->project(~[name: x|$x.name, firm: x|$x.inner.name])"));
    }

    /** Legend-engine answers two rows, other and staff, and cannot run the other two (register
     *  distinct-embedded-line). */
    @Test
    @DisplayName("an Otherwise counts by its embedded lines' values and by its join's key")
    void byAnOtherwisesLines() {
        assertEquals("[[other], [other], [other], [other], [other], [staff]]",
                answer("d::HostOfAnOtherwise.all()->project(~[name: x|$x.name])"));
        assertEquals("[[other, gC], [other, gC], [other, gD], [other, gEX], [other, g], [staff, gE]]",
                answer("d::HostOfAnOtherwise.all()->project(~[name: x|$x.name, firm: x|$x.works.firmName])"));
        assertEquals("[[other, 1], [other, 2], [other, 2], [other, 3], [other, null], [staff, 1]]",
                answer("d::HostOfAnOtherwise.all()->project(~[name: x|$x.name, firm: x|$x.works.fid])"));
    }

    /** Legend-engine refuses each: "Store distinct not allowed in graph fetch flow" (register
     *  distinct-set-graph-fetch). */
    @Test
    @DisplayName("a graph fetch gives an object for each distinct row, at the root and below it")
    void fetchedAsObjects() {
        assertEquals("[[{\"id\":100,\"name\":\"other\"}], [{\"id\":100,\"name\":\"staff\"}], [{\"id\":300,\"name\":\"other\"}]]",
                fetched("d::Plain", "{id,name}"));
        for (String[] owner : List.of(new String[] {"d::Worker", "firm"}, new String[] {"d::Person", "boss"})) {
            String firm = "\"" + owner[1] + "\":";
            assertEquals("[[{\"name\":\"other\"," + firm + "null}], [{\"name\":\"other\"," + firm + "{\"firmName\":\"Acme\"}}], "
                    + "[{\"name\":\"other\"," + firm + "{\"firmName\":\"Bolt\"}}], [{\"name\":\"other\"," + firm
                    + "{\"firmName\":\"Bolt\"}}], [{\"name\":\"staff\"," + firm + "{\"firmName\":\"Acme\"}}]]",
                    fetched(owner[0], "{name," + owner[1] + "{firmName}}"), owner[0]);
        }
        // the second firm's two persons are one object; the first's two come in either order
        String staff = "{\"name\":\"staff\"}";
        String other = "{\"name\":\"other\"}";
        String firms = fetched("d::Firm", "{fid,staff{name}}");
        org.junit.jupiter.api.Assertions.assertTrue(List.of(staff + "," + other, other + "," + staff).stream()
                .map(first -> "[[{\"fid\":1,\"staff\":[" + first + "]}], [{\"fid\":2,\"staff\":[" + other
                        + "]}], [{\"fid\":3,\"staff\":[" + other + "]}]]").anyMatch(firms::equals), firms);
    }

    private String fetched(String type, String tree) {
        String whole = "#{" + type + tree + "}#";
        return answer(type + ".all()->graphFetch(" + whole + ")->serialize(" + whole + ")");
    }

    @Test
    @DisplayName("a value computed through a join counts as its value: the join gives no key")
    void byAValueThroughAJoin() {
        assertEquals("[[Acme], [x]]", answer("d::ThroughAJoin.all()->project(~[name: x|$x.name])"));
    }

    @Test
    @DisplayName("a ~filter through a join keeps rows and gives no key")
    void notByItsFiltersJoin() {
        assertEquals("[[other]]", answer("d::Kept.all()->project(~[name: x|$x.name])"));
        assertEquals("[[C], [null]]", answer("d::KeptPlain.all()->project(~[name: x|$x.name])"));
        assertEquals("[[C, Bolt], [C, Bolt], [null, Bolt]]",
                answer("d::KeptJoined.all()->project(~[name: x|$x.name, firm: x|$x.firm])"));
        assertEquals("[[C], [C], [null]]", answer("d::KeptJoined.all()->project(~[name: x|$x.name])"));
    }

    @Test
    @DisplayName("a property routed to two sets counts by each route's key")
    void byEachRoutesKey() {
        assertEquals("[[other], [other], [other], [other], [other], [staff]]",
                answer("d::Routed.all()->project(~[name: x|$x.name])"));
    }

    @Test
    @DisplayName("an enumeration is distinct by its code: two codes of one value are two rows")
    void byAnEnumerationsCode() {
        assertEquals("[[100, STAFF], [100, STAFF], [300, OTHER], [300, OTHER], [300, null]]",
                answer("d::Coded.all()->project(~[id: x|$x.id, kind: x|$x.kind])"));
    }

    @Test
    @DisplayName("a joined property is distinct by the column its join starts from, whatever the query reads")
    void byAJoinsKey() {
        for (String type : List.of("Joined", "Worker")) {
            String firm = type.equals("Joined") ? "firm" : "firm.firmName";
            assertEquals("[[other, Acme], [other, Bolt], [other, Bolt], [other, null], [staff, Acme]]",
                    answer("d::" + type + ".all()->project(~[name: x|$x.name, firm: x|$x." + firm + "])"), type);
            assertEquals("[[other], [other], [other], [other], [staff]]",
                    answer("d::" + type + ".all()->project(~[name: x|$x.name])"), type);
        }
    }

    @Test
    @DisplayName("a grouped set is distinct by its groups' values")
    void byAGroupsValues() {
        String grouped = MODEL.replace("*d::Plain: Relational { ~distinct ~mainTable [d::DB]PERSON"
                + " id: [d::DB]PERSON.GRP,\n    name: case(equal([d::DB]PERSON.KIND, 'E'), 'staff', 'other') }",
                "*d::Plain: Relational { ~distinct ~groupBy([d::DB]PERSON.KIND) ~mainTable [d::DB]PERSON"
                + " id: count([d::DB]PERSON.ID), name: max([d::DB]PERSON.KIND) }");
        org.junit.jupiter.api.Assertions.assertTrue(grouped.contains("~groupBy"));
        assertEquals("[[1, D], [1, EX], [1, E], [1, null], [2, C]]", Lean.run(grouped,
                "d::Plain.all()->project(~[id: x|$x.id, name: x|$x.name])", "d::RT", connection).rows().stream()
                .map(String::valueOf).sorted().toList().toString());
    }

    @Test
    @DisplayName("a grouped set that sums through a join answers: the join is the sum's, and gives no key")
    void aGroupThatSumsThroughAJoin() {
        assertEquals("[[C, 5], [D, null], [E, 1], [EX, 1], [null, 2]]",
                answer("d::Summed.all()->project(~[name: x|$x.name, total: x|$x.total])"));
    }

    @Test
    @DisplayName("an association's line is its set's: the set is distinct by its key, read or not, from either end")
    void byAnAssociationsKey() {
        assertEquals("[[100, other], [100, staff], [300, other], [300, other], [300, other]]",
                answer("d::Person.all()->project(~[id: x|$x.id, name: x|$x.name])"));
        assertEquals("[[other], [other], [other], [other], [staff]]",
                answer("d::Person.all()->project(~[name: x|$x.name])"));
        assertEquals("[[300], [300], [300]]", answer("d::Person.all()->filter(x|$x.id == 300)->project(~[id: x|$x.id])"));
        assertEquals("[[other, Acme], [other, Bolt], [other, Bolt], [other, null], [staff, Acme]]",
                answer("d::Person.all()->project(~[name: x|$x.name, boss: x|$x.boss.firmName])"));
        assertEquals("[[1, other], [1, staff], [2, other], [3, other]]",
                answer("d::Firm.all()->project(~[firm: x|$x.fid, staff: x|$x.staff.name])"));
        assertEquals("[[1]]", answer("d::Firm.all()->filter(f|$f.staff->exists(s|$s.name == 'staff'))"
                + "->project(~[firm: x|$x.fid])"));
    }

    @Test
    @DisplayName("over a milestoned table, the versions the date selects are what is distinct")
    void byTheComputedValueOfAVersion() {
        assertEquals("[[staff, 1]]", answer("d::Dated.all(%2024-01-15)->project(~[k: x|$x.kind, t: x|$x.total])"));
        assertEquals("[[other, 4], [staff, 1]]",
                answer("d::Dated.all(%2024-03-15)->project(~[k: x|$x.kind, t: x|$x.total])"));
    }
}
