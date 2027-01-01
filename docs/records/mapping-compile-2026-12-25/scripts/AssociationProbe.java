package com.legend.compiler.spec;

import java.io.PrintStream;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): the lines of an association's mapping, good and refused: how many
 * hops and which ids they write, which mapping of the closure writes them and which holds the sets they go between,
 * and what each reader asks of them (a distinct set's keys, a set copied up from an include, a predicate withheld, a
 * chain that starts elsewhere than its set's table). Over {@link RouteProbe}'s model; {@link Fingerprint} writes the
 * answers.
 */
final class AssociationProbe {

    private AssociationProbe() {
    }

    private static final String HOP = "[r::DB]@Firm_Person";
    private static final String HOP2 = "[r::DB]@Firm_Person2";
    private static final String OUT = "[r::DB]@Firm_Link > @Link_Person";
    private static final String BACK = "[r::DB]@Link_Person > @Firm_Link";

    /** The two directions of the firm and its people, by the sets' ids. */
    private static String people(String firm, String person, String out, String back) {
        return RouteProbe.assoc("r::FirmPeople", "people[" + firm + ", " + person + "]: " + out + ", firm[" + person
                + ", " + firm + "]: " + back);
    }

    static void answers(PrintStream to) {
        for (boolean w : new boolean[] {true, false}) {
            String firm = RouteProbe.firm(w, "");
            String firm2 = RouteProbe.set("r::Firm[firm2]", "FIRM", "id: [r::DB] FIRM.ID", w);
            String root = RouteProbe.person("*r::Person[person]", "PERSON", w, "");
            String p2 = RouteProbe.person("r::Person[p2]", "PERSON2", w, "");
            String p1 = RouteProbe.person("r::Person[p1]", "PERSON", w, "");
            String addr = RouteProbe.addr(w);
            String emp = RouteProbe.person("*r::Employee[emp]", "PERSON2", w, ", level: [r::DB] PERSON2.LEVEL");
            String union = "*r::Person: " + RouteProbe.UNION + "p1, p2) }";
            String both = RouteProbe.assoc("r::FirmPeople", "people[firm, person]: " + HOP + ", people[firm, p2]: " + HOP2
                    + ", firm[person, firm]: " + HOP + ", firm[p2, firm]: " + HOP2);
            String pairs = RouteProbe.assoc("r::FirmPeople", "people[firm, p1]: " + HOP + ", people[firm, p2]: " + HOP2
                    + ", firm[p1, firm]: " + HOP + ", firm[p2, firm]: " + HOP2);
            String bareFirm = RouteProbe.set("*r::Firm", "FIRM", "id: [r::DB] FIRM.ID", w);
            String barePerson = RouteProbe.set("*r::Person", "PERSON", "id: [r::DB] PERSON.ID", w);
            String nothing = "r::Nothing: Relational { AssociationMapping ( a[firm, person]: " + HOP + " ) }";
            String[][] cases = {
                {"ids", m("r::M", firm, root, people("firm", "person", HOP, HOP))},
                {"ids-chain", m("r::M", firm, root, people("firm", "person", OUT, BACK))},
                {"ids-chain-one-way", m("r::M", firm, root, people("firm", "person", OUT, HOP))},
                {"ids-hop-then-chain", m("r::M", firm, root, people("firm", "person", HOP, BACK))},
                {"one-line", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "people[firm, person]: " + HOP))},
                {"one-line-back", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "firm[person, firm]: " + HOP))},
                {"no-ids-one-line", m("r::M", bareFirm, barePerson, RouteProbe.assoc("r::FirmPeople", "firm: " + HOP))},
                {"no-ids-named-roots", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))},
                {"no-ids-named-roots-chain", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "people: " + OUT + ", firm: " + BACK))},
                {"root-and-another", m("r::M", firm, root, p2, both)},
                {"another-alone", m("r::M", firm, root, p2, people("firm", "p2", HOP2, HOP2))},
                {"another-alone-chain", m("r::M", firm, root, p2, people("firm", "p2", "[r::DB]@Firm_Link > @Link_Person2", "[r::DB]@Link_Person2 > @Firm_Link"))},
                {"from-another", m("r::M", firm, firm2, root, people("firm2", "person", HOP, HOP))},
                {"from-another-and-root", m("r::M", firm, firm2, root, RouteProbe.assoc("r::FirmPeople",
                        "people[firm, person]: " + HOP + ", people[firm2, person]: " + HOP + ", firm[person, firm]: " + HOP))},
                {"subclass-beside-root", m("r::M", firm, root, emp, people("firm", "emp", HOP2, HOP2))},
                {"subclass-alone", m("r::M", firm, emp, people("firm", "emp", HOP2, HOP2))},
                {"subclass-inheritance", m("r::M", firm, emp, "*r::Person: " + RouteProbe.INHERIT, people("firm", "emp", HOP2, HOP2))},
                {"union-chain", m("r::M", firm, p1, p2, union, RouteProbe.assoc("r::FirmPeople", "people[firm, p1]: " + OUT
                        + ", people[firm, p2]: [r::DB]@Firm_Link > @Link_Person2, firm[p1, firm]: " + BACK + ", firm[p2, firm]: [r::DB]@Link_Person2 > @Firm_Link"))},
                {"union-some-lines", m("r::M", firm, p1, p2, union, RouteProbe.assoc("r::FirmPeople", "people[firm, p1]: " + HOP + ", firm[p1, firm]: " + HOP))},
                {"union-no-ids", m("r::M", firm, p1, p2, union, RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))},
                {"union-both-maps", m("r::Base", firm, p1, p2, union, RouteProbe.assoc("r::FirmPeople", "people[firm, p1]: " + HOP + ", firm[p1, firm]: " + HOP))
                        + m("r::M", "include r::Base", RouteProbe.assoc("r::FirmPeople", "people[firm, p2]: " + HOP2 + ", firm[p2, firm]: " + HOP2))},
                {"unknown-source", m("r::M", firm, root, people("nope", "person", HOP, HOP))},
                {"unknown-target", m("r::M", firm, root, people("firm", "nope", HOP, HOP))},
                {"unknown-both-chain", m("r::M", firm, root, people("nope", "nor", OUT, BACK))},
                {"no-person", m("r::M", firm, people("firm", "person", HOP, HOP))},
                {"no-person-no-ids", m("r::M", firm, RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))},
                {"no-person-chain", m("r::M", firm, people("firm", "person", OUT, BACK))},
                {"no-sets", m("r::M", addr, people("firm", "person", HOP, HOP))},
                {"no-table", m("r::M", firm, addr, RouteProbe.set("*r::Person[person]", "PERSON", "addr: [r::DB]@Person_Addr", w), people("firm", "person", HOP, HOP))},
                {"embedded-person", m("r::M", RouteProbe.set("*r::Site[site]", "PERSON", "name: [r::DB] PERSON.NAME, owner(id: [r::DB] PERSON.ID, name: [r::DB] PERSON.NAME)", w), firm,
                        RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))},
                {"embedded-source", m("r::M", RouteProbe.set("*r::Site[site]", "PERSON", "name: [r::DB] PERSON.NAME, owner(id: [r::DB] PERSON.ID, name: [r::DB] PERSON.NAME)", w), firm,
                        people("firm", "site_owner", HOP, HOP))},
                {"embedded-source-chain", m("r::M", RouteProbe.set("*r::Site[site]", "PERSON", "name: [r::DB] PERSON.NAME, owner(id: [r::DB] PERSON.ID, name: [r::DB] PERSON.NAME)", w), firm,
                        people("firm", "site_owner", OUT, BACK))},
                {"self-hop", m("r::M", root, RouteProbe.assoc("r::Managed", "boss: [r::DB]@Boss, managed: [r::DB]@Boss"))},
                {"self-hop-one-line", m("r::M", root, RouteProbe.assoc("r::Managed", "managed: [r::DB]@Boss"))},
                {"self-two-sets", m("r::M", root, p1, RouteProbe.assoc("r::Managed", "boss[person, p1]: [r::DB]@Boss, managed[p1, person]: [r::DB]@Boss"))},
                {"two-associations", m("r::M", firm, root, addr, people("firm", "person", HOP, HOP),
                        RouteProbe.assoc("r::PersonAddr", "person[addr, person]: [r::DB]@Person_Addr, addr[person, addr]: [r::DB]@Person_Addr"))},
                {"two-of-one-association", m("r::M", firm, root, p2, people("firm", "person", HOP, HOP), people("firm", "p2", HOP2, HOP2))},
                {"unknown", m("r::M", firm, root, nothing)},
                {"unknown-beside-a-known", m("r::M", firm, root, nothing, people("firm", "person", HOP, HOP))},
                {"unknown-included", m("r::Base", firm, root, nothing) + m("r::M", "include r::Base", addr)},
                {"unknown-included-alone", m("r::Base", nothing) + m("r::M", "include r::Base", firm, root)},
                {"unknown-included-beside-a-known", m("r::Base", firm, root, p2, nothing, both) + m("r::M", "include r::Base", addr)},
                {"unknown-included-the-including-maps-one", m("r::Base", firm, root, nothing) + m("r::M", "include r::Base", people("firm", "person", OUT, BACK))},
                {"unknown-included-distinct", m("r::Base", root, nothing)
                        + m("r::M", "include r::Base", firm.replace("Relational { ", "Relational { ~distinct "), people("firm", "person", HOP, HOP))},
                {"unknown-included-twice-removed", m("r::Base", firm, root, nothing) + m("r::Other", "include r::Base") + m("r::M", "include r::Other", addr)},
                {"no-lines", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", ""))},
                {"no-end-included", m("r::Base", firm, root, RouteProbe.assoc("r::FirmPeople", "nope[firm, person]: " + HOP)) + m("r::M", "include r::Base", addr)},
                {"no-end-chain-included", m("r::Base", firm, root, RouteProbe.assoc("r::FirmPeople", "nope[firm, person]: " + OUT)) + m("r::M", "include r::Base", addr)},
                {"join-unknown-first", m("r::M", firm, root, people("firm", "person", "[r::DB]@Nope", HOP))},
                {"join-unknown-second-hop", m("r::M", firm, root, people("firm", "person", "[r::DB]@Firm_Link > @Nope", BACK))},
                {"join-unknown-included", m("r::Base", firm, root, people("firm", "person", HOP, "[r::DB]@Link_Person > @Nope")) + m("r::M", "include r::Base", addr)},
                {"join-unknown-one-set", m("r::M", firm, people("firm", "person", "[r::DB]@Nope", HOP))},
                {"join-unknown-routed", m("r::M", firm, root, p2, people("firm", "p2", "[r::DB]@Nope", HOP2))},
                {"join-in-another-database", m("r::M", firm, root, people("firm", "person", "[r::DB3]@Firm_Person", "[r::DB3]@Firm_Person"))},
                {"join-in-no-database", m("r::M", firm, root, people("firm", "person", "[r::Nope]@Firm_Person", HOP))},
                {"column-line", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "people[firm, person]: [r::DB] PERSON.ID, firm[person, firm]: " + HOP))},
                {"from-elsewhere", m("r::M", firm, root, people("firm", "person", "[r::DB]@Person_Addr", HOP))},
                {"from-elsewhere-chain", m("r::M", firm, root, people("firm", "person", "[r::DB]@Link_Person > @Firm_Link", BACK))},
                {"from-elsewhere-second", m("r::M", firm, root, people("firm", "person", HOP, "[r::DB]@Firm_Addr"))},
                {"from-elsewhere-included-set", m("r::Base", firm, root) + m("r::M", "include r::Base", people("firm", "person", "[r::DB]@Link_Person > @Firm_Link", BACK))},
                {"from-elsewhere-as-a-line-too", m("r::M", RouteProbe.firm(w, ", people[person]: [r::DB]@Link_Person > @Firm_Link"), root,
                        people("firm", "person", "[r::DB]@Link_Person > @Firm_Link", BACK))},
                {"from-elsewhere-as-a-line-elsewhere", m("r::Base", root, people("firm", "person", "[r::DB]@Link_Person > @Firm_Link", BACK))
                        + m("r::M", "include r::Base", RouteProbe.firm(w, ", people[person]: [r::DB]@Link_Person > @Firm_Link"))},
                {"sets-included", m("r::Base", firm, root) + m("r::M", "include r::Base", people("firm", "person", HOP, HOP))},
                {"sets-included-chain", m("r::Base", firm, root) + m("r::M", "include r::Base", people("firm", "person", OUT, BACK))},
                {"sets-included-routed", m("r::Base", firm, root, p2) + m("r::M", "include r::Base", both)},
                {"sets-included-extending", m("r::Base", firm, root, "r::Person[p5] extends [person]: Relational { }") + m("r::M", "include r::Base", people("firm", "p5", HOP, HOP))},
                {"sets-included-extending-alone", m("r::Base", root) + m("r::Other", "include r::Base", "r::Employee[p5] extends [person]: Relational { }")
                        + m("r::M", "include r::Other", firm, people("firm", "p5", HOP, HOP))},
                {"sets-included-store", m("r::Base", firm, root) + m("r::M", "include r::Base[r::DB -> r::DB3]", people("firm", "person", "[r::DB3]@Firm_Person", "[r::DB3]@Firm_Person"))},
                {"sets-included-store-chain", m("r::Base", firm, root, p2) + m("r::M", "include r::Base[r::DB -> r::DB3]",
                        people("firm", "person", "[r::DB3]@Firm_Link > @Link_Person", "[r::DB3]@Link_Person > @Firm_Link"))},
                {"one-set-included", m("r::Base", root) + m("r::M", "include r::Base", firm, people("firm", "person", HOP, HOP))},
                {"one-set-included-chain", m("r::Base", root) + m("r::M", "include r::Base", firm, people("firm", "person", OUT, BACK))},
                {"one-set-included-another-own", m("r::Base", root) + m("r::M", "include r::Base", firm, p2.replace("r::Person[p2]", "*r::Person[p2]"), people("firm", "person", HOP, HOP))},
                {"lines-included", m("r::Base", firm, root, people("firm", "person", HOP, HOP)) + m("r::M", "include r::Base", addr)},
                {"lines-included-chain", m("r::Base", firm, root, people("firm", "person", OUT, BACK)) + m("r::M", "include r::Base", addr)},
                {"lines-included-routed", m("r::Base", firm, root, p2, both) + m("r::M", "include r::Base", addr)},
                {"lines-included-sets-own", m("r::Base", people("firm", "person", OUT, BACK)) + m("r::M", "include r::Base", firm, root)},
                {"lines-included-own-root", m("r::Base", firm, root, people("firm", "person", HOP, HOP)) + m("r::M", "include r::Base", p2.replace("r::Person[p2]", "*r::Person[p2]"))},
                {"lines-included-own-root-no-ids", m("r::Base", firm, root, RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))
                        + m("r::M", "include r::Base", p2.replace("r::Person[p2]", "*r::Person[p2]"))},
                {"lines-included-twice", m("r::Base", firm, root, people("firm", "person", OUT, BACK)) + m("r::Other", "include r::Base") + m("r::Another", "include r::Base")
                        + m("r::M", "include r::Other include r::Another", addr)},
                {"lines-in-both", m("r::Base", firm, root, people("firm", "person", HOP, HOP)) + m("r::M", "include r::Base", p2, people("firm", "p2", HOP2, HOP2))},
                {"distinct", m("r::M", firm.replace("Relational { ", "Relational { ~distinct "), root, people("firm", "person", HOP, HOP))},
                {"distinct-chain", m("r::M", firm.replace("Relational { ", "Relational { ~distinct "), root, people("firm", "person", OUT, BACK))},
                {"distinct-no-ids", m("r::M", firm.replace("Relational { ", "Relational { ~distinct "), root, RouteProbe.assoc("r::FirmPeople", "people: " + HOP + ", firm: " + HOP))},
                {"distinct-back", m("r::M", firm, root.replace("Relational { ", "Relational { ~distinct "), people("firm", "person", HOP, HOP))},
                {"distinct-grouped", m("r::M", firm, RouteProbe.set("*r::Person[person]", "PERSON", "name: [r::DB] PERSON.NAME, id: sum([r::DB] PERSON.ID)", w)
                        .replace("Relational { ", "Relational { ~distinct ~groupBy ( [r::DB] PERSON.NAME, [r::DB] PERSON.FIRM_ID ) "), people("firm", "person", HOP, HOP))},
                {"distinct-lines-included", m("r::Base", firm, people("firm", "person", HOP, HOP)) + m("r::M", "include r::Base", root.replace("Relational { ", "Relational { ~distinct "))},
                {"distinct-lines-included-join-unknown", m("r::Base", firm, people("firm", "person", HOP, "[r::DB]@Nope"))
                        + m("r::M", "include r::Base", root.replace("Relational { ", "Relational { ~distinct "))},
                {"distinct-set-included", m("r::Base", firm, root.replace("Relational { ", "Relational { ~distinct ")) + m("r::M", "include r::Base", people("firm", "person", HOP, HOP))},
                {"distinct-set-included-chain", m("r::Base", firm, root.replace("Relational { ", "Relational { ~distinct ")) + m("r::M", "include r::Base", people("firm", "person", OUT, BACK))},
                {"pure-end", m("r::M", firm, "*r::Person[person]: Pure { ~src r::Firm id: $src.id, name: $src.name }", people("firm", "person", HOP, HOP))},
                {"relation-end", m("r::M", firm, RouteProbe.people(), people("firm", "pf", HOP2, HOP2))},
                {"relation-end-chain", m("r::M", firm, RouteProbe.people(), people("firm", "pf", OUT, BACK))},
                {"edge-point", m("r::M", firm, root, RouteProbe.assoc("r::FirmPeople", "peopleAllVersions[firm, person]: " + HOP + ", firm[person, firm]: " + HOP))},
            };
            for (String[] c : cases) {
                to.println("== " + c[0] + (w ? "-written" : "-inferred"));
                Fingerprint.answer(RouteProbe.HEAD + c[1], to);
                Fingerprint.functions(RouteProbe.HEAD + c[1], "r::",
                        java.util.List.of("r::Another", "r::Base", "r::M", "r::Other"), to);
            }
        }
    }

    private static String m(String name, String... parts) {
        return RouteProbe.mapping(name, parts);
    }
}
