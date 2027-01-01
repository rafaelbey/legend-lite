package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A set that extends another and maps a property its parent maps: the child's lines stand for the property alone,
 *  whatever each is (a join, an embedded object with an Otherwise) and whatever set the parent's went to. The answers
 *  are legend-engine 4.145.0's, but of a union that holds the child beside a set with the parent's line (register
 *  childs-line-in-a-union). */
class ExtendedSetOverridesTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::Firm { id: Integer[1]; name: String[0..1]; city: String[0..1]; }
            Class t::OtherwiseOverJoin { id: Integer[1]; firm: t::Firm[0..1]; }
            Class t::JoinOverOtherwise { id: Integer[1]; firm: t::Firm[0..1]; }
            Class t::TwoLevels { id: Integer[1]; firm: t::Firm[0..1]; }
            Class t::OtherSet { id: Integer[1]; firm: t::Firm[0..1]; }
            Class t::OneOfTwo { id: Integer[1]; firm: t::Firm[*]; }
            Class t::Site { label: String[0..1]; }
            Class t::BesideItsParent { id: Integer[1]; site: t::Site[*]; }
            Class t::BesideAnHeir { id: Integer[1]; site: t::Site[*]; }
            Class t::BesideAnother { id: Integer[1]; site: t::Site[*]; }
            Class t::NoneOfItsOwn { id: Integer[1]; firm: t::Firm[*]; }
            Class t::BothOtherwise { id: Integer[1]; firm: t::Firm[0..1]; }
            ###Relational
            Database t::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, F_NAME VARCHAR(20), FIRM_ID INTEGER, FIRM2_ID INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), CITY VARCHAR(20))
              Join Person_Firm(PERSON.FIRM_ID = FIRM.ID)
              Join Person_Firm2(PERSON.FIRM2_ID = FIRM.ID)
            )
            ###Mapping
            Mapping t::M
            (
              *t::Firm[f]: Relational { ~mainTable [t::DB]FIRM id: [t::DB]FIRM.ID, name: [t::DB]FIRM.NAME, city: [t::DB]FIRM.CITY }
              t::OtherwiseOverJoin[pBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm[f]: [t::DB]@Person_Firm2 }
              *t::OtherwiseOverJoin[p] extends [pBase]: Relational { firm ( name: [t::DB]PERSON.F_NAME ) Otherwise([f]: [t::DB]@Person_Firm) }
              t::JoinOverOtherwise[qBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm ( name: [t::DB]PERSON.F_NAME ) Otherwise([f]: [t::DB]@Person_Firm2) }
              *t::JoinOverOtherwise[q] extends [qBase]: Relational { firm[f]: [t::DB]@Person_Firm }
              t::TwoLevels[rBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm[f]: [t::DB]@Person_Firm2 }
              t::TwoLevels[rMid] extends [rBase]: Relational { }
              *t::TwoLevels[r] extends [rMid]: Relational { firm ( name: [t::DB]PERSON.F_NAME ) Otherwise([f]: [t::DB]@Person_Firm) }
              t::BothOtherwise[sBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm ( name: [t::DB]PERSON.F_NAME ) Otherwise([f]: [t::DB]@Person_Firm2) }
              *t::BothOtherwise[s] extends [sBase]: Relational { firm ( name: [t::DB]PERSON.F_NAME ) Otherwise([f]: [t::DB]@Person_Firm) }
              t::Firm[f2]: Relational { ~mainTable [t::DB]FIRM id: [t::DB]FIRM.ID, name: [t::DB]FIRM.CITY, city: [t::DB]FIRM.NAME }
              t::OtherSet[tBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm[f]: [t::DB]@Person_Firm2 }
              *t::OtherSet[t] extends [tBase]: Relational { firm[f2]: [t::DB]@Person_Firm }
              t::OneOfTwo[uBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm[f]: [t::DB]@Person_Firm2, firm[f2]: [t::DB]@Person_Firm2 }
              *t::OneOfTwo[u] extends [uBase]: Relational { firm[f]: [t::DB]@Person_Firm }
              t::NoneOfItsOwn[vBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, firm[f]: [t::DB]@Person_Firm2, firm[f2]: [t::DB]@Person_Firm2 }
              *t::NoneOfItsOwn[v] extends [vBase]: Relational { }
              *t::Site[site]: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(site1, site2) }
              t::Site[site1]: Relational { ~mainTable [t::DB]FIRM label: [t::DB]FIRM.NAME }
              t::Site[site2]: Relational { ~mainTable [t::DB]FIRM label: [t::DB]FIRM.CITY }
              t::BesideItsParent[xBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, site[site1]: [t::DB]@Person_Firm2 }
              t::BesideItsParent[x1] extends [xBase]: Relational { site[site2]: [t::DB]@Person_Firm }
              *t::BesideItsParent[x]: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(x1, xBase) }
              t::BesideAnHeir[yBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, site[site1]: [t::DB]@Person_Firm2 }
              t::BesideAnHeir[y1] extends [yBase]: Relational { site[site2]: [t::DB]@Person_Firm }
              t::BesideAnHeir[y2] extends [yBase]: Relational { }
              *t::BesideAnHeir[y]: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(y1, y2) }
              t::BesideAnother[zBase]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, site[site1]: [t::DB]@Person_Firm2 }
              t::BesideAnother[z1] extends [zBase]: Relational { site[site2]: [t::DB]@Person_Firm }
              t::BesideAnother[z2]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, site[site1]: [t::DB]@Person_Firm }
              *t::BesideAnother[z]: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(z1, z2) }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "PERSON", List.of(
                            List.of("1", "emb1", "1", "2"),
                            List.of("2", "emb2", "2", "1"),
                            Arrays.asList("3", "emb3", null, "2"),
                            Arrays.asList("4", "emb4", "1", null)),
                    "FIRM", List.of(
                            List.of("1", "Acme", "London"),
                            List.of("2", "Bond", "Paris"))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    /** The rows {@code query} answers, in no order. */
    private String rows(String query) {
        return Lean.run(MODEL, query, "t::RT", connection).rows().stream().map(String::valueOf).sorted().toList()
                .toString();
    }

    @Test
    void anOtherwiseOverTheParentsJoin() {
        assertEquals("[[1, London], [2, Paris], [3, null], [4, London]]",
                rows("t::OtherwiseOverJoin.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
        assertEquals("[[1, emb1], [2, emb2], [3, emb3], [4, emb4]]",
                rows("t::OtherwiseOverJoin.all()->project(~[id: x|$x.id, name: x|$x.firm.name])"));
        assertEquals("[[1], [4]]",
                rows("t::OtherwiseOverJoin.all()->filter(x|$x.firm.city == 'London')->project(~[id: x|$x.id])"));
        assertEquals("[[{\"id\":1,\"firm\":{\"name\":\"Acme\",\"city\":\"London\"}}], [{\"id\":2,\"firm\":{\"name\":\"Bond\",\"city\":\"Paris\"}}], "
                + "[{\"id\":3,\"firm\":null}], [{\"id\":4,\"firm\":{\"name\":\"Acme\",\"city\":\"London\"}}]]",
                rows("t::OtherwiseOverJoin.all()->graphFetch(#{t::OtherwiseOverJoin{id,firm{name,city}}}#)"
                        + "->serialize(#{t::OtherwiseOverJoin{id,firm{name,city}}}#)"));
    }

    @Test
    void aJoinOverTheParentsOtherwise() {
        assertEquals("[[1, London, Acme], [2, Paris, Bond], [3, null, null], [4, London, Acme]]",
                rows("t::JoinOverOtherwise.all()->project(~[id: x|$x.id, city: x|$x.firm.city, name: x|$x.firm.name])"));
    }

    @Test
    void overTwoLevels() {
        assertEquals("[[1, London], [2, Paris], [3, null], [4, London]]",
                rows("t::TwoLevels.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
    }

    @Test
    void anOtherwiseOverTheParentsOtherwise() {
        assertEquals("[[1, London], [2, Paris], [3, null], [4, London]]",
                rows("t::BothOtherwise.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
    }

    @Test
    void aLineToAnotherSetThanTheParents() {
        assertEquals("[[1, Acme], [2, Bond], [3, null], [4, Acme]]",
                rows("t::OtherSet.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
    }

    @Test
    void oneLineForTheParentsTwo() {
        assertEquals("[[1, London], [2, Paris], [3, null], [4, London]]",
                rows("t::OneOfTwo.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
    }

    @Test
    void theParentsLinesWhereTheChildHasNone() {
        assertEquals("[[1, Paris], [2, London], [3, Paris], [4, null]]",
                rows("t::NoneOfItsOwn.all()->project(~[id: x|$x.id, city: x|$x.firm.city])"));
    }

    /** Legend-engine reads the parent's line for the child too here (1 Bond, 2 Acme and 3 Bond twice, no 3 null). */
    @Test
    void inAUnionBesideASetWithTheParentsLine() {
        for (String union : List.of("BesideItsParent", "BesideAnHeir")) {
            assertEquals("[[1, Bond], [1, London], [2, Acme], [2, Paris], [3, Bond], [3, null], [4, London], [4, null]]",
                    rows("t::" + union + ".all()->project(~[id: x|$x.id, site: x|$x.site.label])"), union);
        }
    }

    @Test
    void inAUnionBesideAnUnrelatedSet() {
        assertEquals("[[1, Acme], [1, London], [2, Bond], [2, Paris], [3, null], [3, null], [4, Acme], [4, London]]",
                rows("t::BesideAnother.all()->project(~[id: x|$x.id, site: x|$x.site.label])"));
    }
}
