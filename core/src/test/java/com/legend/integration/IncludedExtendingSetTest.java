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

/** An association written in an included mapping, for a set another extends: the extending set, its class's root, has the
 *  line, and everything else it takes from the set it extends. The answers are legend-engine 4.145.0's. */
class IncludedExtendingSetTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::Firm { id: Integer[1]; legal: String[1]; }
            Class t::Person { id: Integer[1]; name: String[1]; tag: String[0..1]; }
            Association t::PersonFirm { firm: t::Firm[0..1]; staff: t::Person[*]; }
            ###Relational
            Database t::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), FIRM INTEGER, TAG VARCHAR(9))
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(20))
              Join PF(PERSON.FIRM = FIRM.ID)
            )
            ###Mapping
            Mapping t::Base
            (
              t::Person[p]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, name: [t::DB]PERSON.NAME }
              *t::Person[p2] extends [p]: Relational { tag: [t::DB]PERSON.TAG }
              *t::Firm[f]: Relational { ~mainTable [t::DB]FIRM id: [t::DB]FIRM.ID, legal: [t::DB]FIRM.LEGAL }
              t::PersonFirm: Relational { AssociationMapping ( firm[p, f]: [t::DB]@PF, staff[f, p]: [t::DB]@PF ) }
            )
            Mapping t::M ( include t::Base )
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
                            List.of("10", "ann", "100", "x"),
                            Arrays.asList("11", "bob", null, "y"),
                            Arrays.asList("12", "cid", "101", null),
                            List.of("13", "dee", "100", "z")),
                    "FIRM", List.of(
                            List.of("100", "Acme"),
                            List.of("101", "Bond"),
                            List.of("102", "Cost"))));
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
    void fromTheExtendingSet() {
        assertEquals("[[10, x, Acme], [11, y, null], [12, null, Bond], [13, z, Acme]]",
                rows("t::Person.all()->project(~[id: x|$x.id, tag: x|$x.tag, firm: x|$x.firm.legal])"));
        assertEquals("[[10], [13]]",
                rows("t::Person.all()->filter(x|$x.firm.legal == 'Acme')->project(~[id: x|$x.id])"));
        assertEquals("[[11]]",
                rows("t::Person.all()->filter(x|$x.firm->isEmpty())->project(~[id: x|$x.id])"));
    }

    @Test
    void toIt() {
        assertEquals("[[100, ann], [100, dee], [101, cid], [102, null]]",
                rows("t::Firm.all()->project(~[id: x|$x.id, staff: x|$x.staff.name])"));
        assertEquals("[[100]]",
                rows("t::Firm.all()->filter(x|$x.staff->exists(s|$s.name == 'dee'))->project(~[id: x|$x.id])"));
    }
}
