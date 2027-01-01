package com.legend.compiler.spec;

import java.io.PrintStream;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): relational sets' main tables and filters through joins, and
 * association lines' chains, good and refused; {@link Fingerprint} writes what a build answers of each.
 */
final class RelationalSetProbe {

    private RelationalSetProbe() {
    }

    static final String HEAD = """
            ###Pure
            Class p::Firm { id: Integer[1]; name: String[0..1]; }
            Class p::Person { id: Integer[1]; name: String[0..1]; }
            Class p::Employee extends p::Person { level: Integer[0..1]; }
            Class p::Addr { city: String[0..1]; }
            Association p::PersonAddr { person: p::Person[0..1]; addr: p::Addr[0..1]; }

            ###Relational
            Database p::DB
            (
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER, ADDR_ID INTEGER, LEVEL INTEGER)
              Table ADDR (ID INTEGER PRIMARY KEY, CITY VARCHAR(100), LINK_ID INTEGER)
              Table LINK (ID INTEGER PRIMARY KEY, PERSON_ID INTEGER)
              Join Person_Firm(PERSON.FIRM_ID = FIRM.ID)
              Join Person_Addr(PERSON.ADDR_ID = ADDR.ID)
              Join Addr_Link(ADDR.LINK_ID = LINK.ID)
              Join Link_Person(LINK.PERSON_ID = PERSON.ID)
              Join Firm_Addr(FIRM.ID = ADDR.ID)
              Filter FirmFilter(FIRM.NAME = 'x')
              Filter AddrFilter(ADDR.CITY = 'x')
            )
            Database p::DB2
            (
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(100))
              Table OTHER (ID INTEGER PRIMARY KEY)
            )
            Database p::DB3 ( include p::DB )

            ###Mapping
            """;

    static final String PERSON = "*p::Person[person]: Relational { ~mainTable [p::DB] PERSON  id: [p::DB] PERSON.ID, name: [p::DB] PERSON.NAME }";
    static final String PERSON_INFERRED = "*p::Person[person]: Relational { id: [p::DB] PERSON.ID, name: [p::DB] PERSON.NAME }";
    static final String PERSON_TWO = "*p::Person[person]: Relational { id: [p::DB] PERSON.ID, name: [p::DB] ADDR.CITY }";
    static final String PERSON_BAD = "*p::Person[person]: Relational { ~mainTable [p::DB] PERSON  id: [p::DB] PERSON.ID, nope: [p::DB] PERSON.NAME }";
    static final String ADDR = "*p::Addr[addr]: Relational { ~mainTable [p::DB] ADDR  city: [p::DB] ADDR.CITY }";
    static final String ADDR_INFERRED = "*p::Addr[addr]: Relational { city: [p::DB] ADDR.CITY }";

    static String firm(String body) {
        return "*p::Firm[firm]: Relational { " + body + " }";
    }

    static String assoc(String lines) {
        return "p::PersonAddr: Relational { AssociationMapping ( " + lines + " ) }";
    }

    static String mapping(String... parts) {
        return "Mapping p::M\n(\n  " + String.join("\n  ", parts) + "\n)\n";
    }

    static void answers(PrintStream to) {
        String cols = "id: [p::DB] FIRM.ID, name: [p::DB] FIRM.NAME";
        String good = "~filter [p::DB] @Firm_Addr | [p::DB] AddrFilter ";
        String off = "~filter [p::DB] @Person_Addr | [p::DB] AddrFilter ";
        String[][] cases = {
            {"firm-written", mapping(firm("~mainTable [p::DB] FIRM " + cols))},
            {"firm-inferred", mapping(firm(cols))},
            {"firm-two-tables", mapping(firm("id: [p::DB] FIRM.ID, name: [p::DB] ADDR.CITY"))},
            {"firm-two-dbs", mapping(firm("id: [p::DB] FIRM.ID, name: [p::DB2] FIRM.NAME"))},
            {"firm-included-db", mapping(firm("id: [p::DB] FIRM.ID, name: [p::DB3] FIRM.NAME"))},
            {"firm-unknown-db", mapping(firm("~mainTable [p::Nope] FIRM " + cols))},
            {"firm-unknown-table", mapping(firm("~mainTable [p::DB] NOPE " + cols))},
            {"firm-no-columns", mapping(firm("name: [p::DB] @Firm_Addr | ADDR.CITY"))},
            {"firm-no-lines", mapping(firm(""))},
            {"filter-direct", mapping(firm("~filter [p::DB] FirmFilter ~mainTable [p::DB] FIRM " + cols))},
            {"filter-direct-inferred", mapping(firm("~filter [p::DB] FirmFilter " + cols))},
            {"filter-join", mapping(firm(good + "~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-inferred", mapping(firm(good + cols))},
            {"filter-join-off", mapping(firm(off + "~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-off-inferred", mapping(firm(off + cols))},
            {"filter-join-off-two-tables", mapping(firm(off + "id: [p::DB] FIRM.ID, name: [p::DB] ADDR.CITY"))},
            {"filter-join-off-unknown-property", mapping(firm(off + "~mainTable [p::DB] FIRM " + cols + ", nope: [p::DB] FIRM.NAME"))},
            {"filter-join-off-unknown-table", mapping(firm(off + "~mainTable [p::DB] NOPE " + cols))},
            {"filter-join-off-no-columns", mapping(firm(off + "name: [p::DB] @Firm_Addr | ADDR.CITY"))},
            {"filter-join-unknown-join", mapping(firm("~filter [p::DB] @Nope | [p::DB] AddrFilter ~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-unknown-filter", mapping(firm("~filter [p::DB] @Firm_Addr | [p::DB] Nope ~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-two-hops", mapping(firm("~filter [p::DB] @Firm_Addr > @Addr_Link | [p::DB] AddrFilter ~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-two-hops-off", mapping(firm("~filter [p::DB] @Firm_Addr > @Person_Firm | [p::DB] AddrFilter ~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-inner", mapping(firm("~filter [p::DB] (INNER) @Firm_Addr | [p::DB] AddrFilter ~mainTable [p::DB] FIRM " + cols))},
            {"filter-join-inner-off", mapping(firm("~filter [p::DB] (INNER) @Person_Addr | [p::DB] AddrFilter ~mainTable [p::DB] FIRM " + cols))},
            {"extends-filter-off", mapping(firm("~mainTable [p::DB] FIRM " + cols),
                    "p::Firm[firm2] extends [firm]: Relational { " + off + " }")},
            {"extends-filter-good", mapping(firm("~mainTable [p::DB] FIRM " + cols),
                    "p::Firm[firm2] extends [firm]: Relational { " + good + " }")},
            {"extends-inferred", mapping(firm(cols), "p::Firm[firm2] extends [firm]: Relational { " + off + " }")},
            {"two-sets-second-off", mapping(firm("~mainTable [p::DB] FIRM " + cols), PERSON,
                    "p::Person[person2]: Relational { " + "~filter [p::DB] @Firm_Addr | [p::DB] AddrFilter ~mainTable [p::DB] PERSON  id: [p::DB] PERSON.ID }")},
            {"assoc-one-hop", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Person_Addr"))},
            {"assoc-one-hop-inferred", mapping(PERSON_INFERRED, ADDR_INFERRED, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Person_Addr"))},
            {"assoc-two-hops", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Person_Firm > @Firm_Addr"))},
            {"assoc-two-hops-inferred", mapping(PERSON_INFERRED, ADDR_INFERRED, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Person_Firm > @Firm_Addr"))},
            {"assoc-one-hop-off", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link"))},
            {"assoc-one-hop-off-inferred", mapping(PERSON_INFERRED, ADDR_INFERRED, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link"))},
            {"assoc-two-hops-off", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Firm_Addr > @Addr_Link"))},
            {"assoc-two-hops-off-inferred", mapping(PERSON_INFERRED, ADDR_INFERRED, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Firm_Addr > @Addr_Link"))},
            {"assoc-off-source-two-tables", mapping(PERSON_TWO, ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link"))},
            {"assoc-two-hops-source-two-tables", mapping(PERSON_TWO, ADDR, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Person_Firm > @Firm_Addr"))},
            {"assoc-off-source-unknown-property", mapping(PERSON_BAD, ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link"))},
            {"assoc-unknown-join", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Nope"))},
            {"assoc-two-hops-unknown-join", mapping(PERSON, ADDR, assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Person_Firm > @Nope"))},
            {"assoc-no-source-set", mapping(ADDR, assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Person_Addr"))},
            {"assoc-included", "Mapping p::Base\n(\n  " + PERSON + "\n  " + ADDR + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Person_Addr") + "\n)\n"},
            {"assoc-included-two-hops", "Mapping p::Base\n(\n  " + PERSON + "\n  " + ADDR + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Person_Firm > @Firm_Addr") + "\n)\n"},
            {"assoc-included-off", "Mapping p::Base\n(\n  " + PERSON + "\n  " + ADDR + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link") + "\n)\n"},
            {"assoc-included-off-inferred", "Mapping p::Base\n(\n  " + PERSON_INFERRED + "\n  " + ADDR_INFERRED + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link") + "\n)\n"},
            {"assoc-included-two-hops-off-inferred", "Mapping p::Base\n(\n  " + PERSON_INFERRED + "\n  " + ADDR_INFERRED + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Addr_Link > @Link_Person, addr[person, addr]: [p::DB]@Firm_Addr > @Addr_Link") + "\n)\n"},
            {"assoc-included-source-two-tables", "Mapping p::Base\n(\n  " + PERSON_TWO + "\n  " + ADDR + "\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  " + assoc("person[addr, person]: [p::DB]@Person_Addr, addr[person, addr]: [p::DB]@Addr_Link") + "\n)\n"},
            {"inheritance-one-member", mapping(
                    "*p::Person: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }",
                    "*p::Employee[emp]: Relational { ~mainTable [p::DB] PERSON  id: [p::DB] PERSON.ID, level: [p::DB] PERSON.LEVEL }")},
            {"inheritance-one-member-inferred", mapping(
                    "*p::Person: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }",
                    "*p::Employee[emp]: Relational { id: [p::DB] PERSON.ID, level: [p::DB] PERSON.LEVEL }")},
            {"inheritance-one-member-two-tables", mapping(
                    "*p::Person: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }",
                    "*p::Employee[emp]: Relational { id: [p::DB] PERSON.ID, level: [p::DB] ADDR.ID }")},
            {"inheritance-included-member", "Mapping p::Base\n(\n  *p::Employee[emp]: Relational { id: [p::DB] PERSON.ID, level: [p::DB] PERSON.LEVEL }\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  *p::Person: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }\n)\n"},
            {"inheritance-included-member-filter-off", "Mapping p::Base\n(\n  *p::Employee[emp]: Relational { ~filter [p::DB] @Firm_Addr | [p::DB] AddrFilter id: [p::DB] PERSON.ID, level: [p::DB] PERSON.LEVEL }\n)\n"
                    + "Mapping p::M\n(\n  include p::Base\n  *p::Person: Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }\n)\n"},
            {"implied-ancestor-lines", mapping(PERSON_INFERRED,
                    "*p::Employee[emp]: Relational { " + "~filter [p::DB] @Firm_Addr | [p::DB] AddrFilter level: [p::DB] PERSON.LEVEL }")},
        };
        for (String[] c : cases) {
            to.println("== " + c[0]);
            Fingerprint.answer(HEAD + c[1], to);
        }
    }
}
