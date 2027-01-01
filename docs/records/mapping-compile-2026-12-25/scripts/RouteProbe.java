package com.legend.compiler.spec;

import java.io.PrintStream;

/**
 * RECORD (docs/records/mapping-compile-2026-12-25): what a line of a mapping references of another set, good and
 * refused: a route's set (its mapping's own, an included one, one no include shows), a union's members, an
 * association's ends, an aggregate view's set; with the main tables written and with none; {@link Fingerprint}
 * writes what a build answers of each, and what every generated function types to.
 */
final class RouteProbe {

    private RouteProbe() {
    }

    static final String HEAD = """
            ###Pure
            Class r::Firm { id: Integer[1]; name: String[0..1]; }
            Class r::Person { id: Integer[1]; name: String[0..1]; }
            Class r::Employee extends r::Person { level: Integer[0..1]; }
            Class r::Manager extends r::Employee { team: Integer[0..1]; }
            Class r::Addr { id: Integer[1]; city: String[0..1]; }
            Class r::Site { name: String[0..1]; home: r::Addr[0..1]; away: r::Block[0..1]; owner: r::Person[0..1]; }
            Class r::Block { name: String[0..1]; home: r::Addr[0..1]; owner: r::Person[0..1]; }
            Class r::Node { id: Integer[1]; next: r::Node[0..1]; firm: r::Firm[0..1]; }
            Association r::FirmPeople { firm: r::Firm[0..1]; people: r::Person[*]; }
            Association r::PersonAddr { person: r::Person[*]; addr: r::Addr[0..1]; }
            Association r::Managed { managed: r::Person[*]; boss: r::Person[0..1]; }
            function r::people(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{r::DB.PERSON2}# }

            ###Relational
            Database r::DB
            (
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), ADDR_ID INTEGER)
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER, ADDR_ID INTEGER, LEVEL INTEGER, BOSS_ID INTEGER)
              Table PERSON2 (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), FIRM_ID INTEGER, ADDR_ID INTEGER, LEVEL INTEGER, BOSS_ID INTEGER)
              Table PERSON3 (ID INTEGER PRIMARY KEY, TAG VARCHAR(10) PRIMARY KEY, NAME VARCHAR(100), FIRM_REF INTEGER)
              Table ADDR (ID INTEGER PRIMARY KEY, CITY VARCHAR(100))
              Table LINK (ID INTEGER PRIMARY KEY, FIRM_ID INTEGER, PERSON_ID INTEGER)
              Join Firm_Person(FIRM.ID = PERSON.FIRM_ID)
              Join Firm_Person2(FIRM.ID = PERSON2.FIRM_ID)
              Join Firm_Person3(FIRM.ID = PERSON3.FIRM_REF)
              Join Firm_Link(FIRM.ID = LINK.FIRM_ID)
              Join Link_Person(LINK.PERSON_ID = PERSON.ID)
              Join Link_Person2(LINK.PERSON_ID = PERSON2.ID)
              Join Person_Addr(PERSON.ADDR_ID = ADDR.ID)
              Join Person2_Addr(PERSON2.ADDR_ID = ADDR.ID)
              Join Firm_Addr(FIRM.ADDR_ID = ADDR.ID)
              Join Boss(PERSON.BOSS_ID = {target}.ID)
              View PEOPLE (ID: PERSON.ID PRIMARY KEY, NAME: PERSON.NAME, FIRM_ID: PERSON.FIRM_ID)
              Join Firm_People(FIRM.ID = PEOPLE.FIRM_ID)
            )
            Database r::DB3 ( include r::DB )

            ###Mapping
            """;

    static final String UNION = "Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(";
    static final String INHERIT = "Operation { meta::pure::router::operations::inheritance_OperationSetImplementation_1__SetImplementation_MANY_() }";

    /** A relational set of {@code cls}, its table written ({@code W}) or left to its columns ({@code I}). */
    static String set(String head, String table, String lines, boolean written) {
        return head + ": Relational { " + (written ? "~mainTable [r::DB] " + table + " " : "") + lines + " }";
    }

    static String firm(boolean w, String more) {
        return set("*r::Firm[firm]", "FIRM", "id: [r::DB] FIRM.ID, name: [r::DB] FIRM.NAME" + more, w);
    }

    static String addr(boolean w) {
        return set("*r::Addr[addr]", "ADDR", "id: [r::DB] ADDR.ID, city: [r::DB] ADDR.CITY", w);
    }

    static String person(String head, String table, boolean w, String more) {
        return set(head, table, "id: [r::DB] " + table + ".ID, name: [r::DB] " + table + ".NAME" + more, w);
    }

    static String mapping(String name, String... parts) {
        return "Mapping " + name + "\n(\n  " + String.join("\n  ", parts) + "\n)\n";
    }

    static String assoc(String name, String lines) {
        return name + ": Relational { AssociationMapping ( " + lines + " ) }";
    }

    static void answers(PrintStream to) {
        for (boolean w : new boolean[] {true, false}) {
            String as = w ? "-written" : "-inferred";
            String p1 = person("r::Person[p1]", "PERSON", w, "");
            String p2 = person("r::Person[p2]", "PERSON2", w, "");
            String p3 = person("r::Person[p3]", "PERSON3", w, "");
            String root = person("*r::Person[person]", "PERSON", w, "");
            String emp = person("*r::Employee[emp]", "PERSON2", w, ", level: [r::DB] PERSON2.LEVEL");
            String union = "*r::Person: " + UNION + "p1, p2) }";
            String union3 = "*r::Person: " + UNION + "p1, p2, p3) }";
            String routes = ", people[p1]: [r::DB]@Firm_Person, people[p2]: [r::DB]@Firm_Person2";
            String people = assoc("r::FirmPeople", "people[firm, p1]: [r::DB]@Firm_Person, people[firm, p2]: [r::DB]@Firm_Person2,"
                    + " firm[p1, firm]: [r::DB]@Firm_Person, firm[p2, firm]: [r::DB]@Firm_Person2");
            String chains = ", people[p1]: [r::DB]@Firm_Link > @Link_Person, people[p2]: [r::DB]@Firm_Link > @Link_Person2";
            String[][] cases = {
                {"union-routes", mapping("r::M", firm(w, routes), p1, p2, union)},
                {"union-routes-one-named", mapping("r::M", firm(w, ", people[p1]: [r::DB]@Firm_Person, people: [r::DB]@Firm_Person2"), p1, p2, union)},
                {"union-routes-chains", mapping("r::M", firm(w, chains), p1, p2, union)},
                {"union-routes-chain-and-hop", mapping("r::M", firm(w, ", people[p1]: [r::DB]@Firm_Link > @Link_Person, people[p2]: [r::DB]@Firm_Person2"), p1, p2, union)},
                {"union-three-keys", mapping("r::M", firm(w, routes + ", people[p3]: [r::DB]@Firm_Person3"), p1, p2, p3, union3)},
                {"union-association", mapping("r::M", firm(w, ""), p1, p2, union, people)},
                {"union-member-lines", mapping("r::M", firm(w, ""), addr(w),
                        person("r::Person[p1]", "PERSON", w, ", addr: [r::DB]@Person_Addr"),
                        person("r::Person[p2]", "PERSON2", w, ", addr: [r::DB]@Person2_Addr"), union)},
                {"union-member-two-tables", mapping("r::M", firm(w, routes), p1,
                        set("r::Person[p2]", "PERSON2", "id: [r::DB] PERSON2.ID, name: [r::DB] PERSON.NAME", w), union)},
                {"union-member-no-column", mapping("r::M", firm(w, routes), p1,
                        set("r::Person[p2]", "PERSON2", "addr: [r::DB]@Person2_Addr", w), addr(w), union)},
                {"union-member-unknown", mapping("r::M", firm(w, routes), p1, union)},
                {"union-member-pure", mapping("r::M", firm(w, routes), p1, "r::Person[p2]: Pure { ~src r::Firm id: $src.id, name: $src.name }", union)},
                {"union-included", mapping("r::Base", p1, p2, union) + mapping("r::M", "include r::Base", firm(w, routes))},
                {"union-included-association", mapping("r::Base", firm(w, ""), p1, p2, union) + mapping("r::M", "include r::Base", people)},
                {"union-included-chains", mapping("r::Base", p1, p2, union) + mapping("r::M", "include r::Base", firm(w, chains))},
                {"union-included-unknown-member", mapping("r::Base", p1, union) + mapping("r::M", "include r::Base", firm(w, routes))},
                {"union-of-included-members", mapping("r::Base", p1, p2) + mapping("r::M", "include r::Base", union, firm(w, routes))},
                {"union-extended-member", mapping("r::M", firm(w, ", people[p1]: [r::DB]@Firm_Person, people[p4]: [r::DB]@Firm_Person2"), p1, p2,
                        "r::Person[p4] extends [p2]: Relational { name: [r::DB] PERSON2.NAME }", union)},
                {"union-self-association", mapping("r::M", p1, p2, union,
                        assoc("r::Managed", "boss[p1, p1]: [r::DB]@Boss, managed[p1, p1]: [r::DB]@Boss"))},
                {"two-lines-no-union", mapping("r::M", firm(w, routes), p1, p2)},
                {"pin-other-set", mapping("r::M", firm(w, ", people[p2]: [r::DB]@Firm_Person2"), root, p2)},
                {"pin-other-set-chain", mapping("r::M", firm(w, ", people[p2]: [r::DB]@Firm_Link > @Link_Person2"), root, p2)},
                {"pin-subclass", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2"), root, emp)},
                {"pin-subclass-alone", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2"), emp)},
                {"pin-subclass-alone-chain", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Link > @Link_Person2"), emp)},
                {"pin-subclass-two", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2, people[man]: [r::DB]@Firm_Person"), emp,
                        person("*r::Manager[man]", "PERSON", w, ", team: [r::DB] PERSON.LEVEL"))},
                {"pin-subclass-inheritance", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2, people[man]: [r::DB]@Firm_Person"), emp,
                        person("*r::Manager[man]", "PERSON", w, ", team: [r::DB] PERSON.LEVEL"), "*r::Person: " + INHERIT)},
                {"pin-subclass-no-table", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2"), emp, addr(w),
                        set("*r::Person[person]", "PERSON", "addr: [r::DB]@Person_Addr", w))},
                {"pin-other-class", mapping("r::M", firm(w, ", people[addr]: [r::DB]@Firm_Addr"), root, addr(w))},
                {"pin-other-class-alone", mapping("r::M", firm(w, ", people[addr]: [r::DB]@Firm_Addr"), addr(w))},
                {"pin-unknown", mapping("r::M", firm(w, ", people[nope]: [r::DB]@Firm_Person2"), root)},
                {"pin-unknown-alone", mapping("r::M", firm(w, ", people[nope]: [r::DB]@Firm_Person2"))},
                {"pin-included", mapping("r::Base", root, p2) + mapping("r::M", "include r::Base", firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-included-root", mapping("r::Base", root) + mapping("r::M", "include r::Base", firm(w, ", people[person]: [r::DB]@Firm_Person"))},
                {"pin-included-store", mapping("r::Base", root, p2)
                        + mapping("r::M", "include r::Base[r::DB -> r::DB3]", firm(w, ", people[p2]: [r::DB3]@Firm_Person2"))},
                {"pin-not-visible", mapping("r::Other", root, p2) + mapping("r::M", firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-not-visible-beside-root", mapping("r::Other", p2) + mapping("r::M", root, firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-not-visible-ambiguous", mapping("r::Other", root, p2) + mapping("r::Another", p2)
                        + mapping("r::M", root, firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-not-visible-two-tables", mapping("r::Other",
                        set("*r::Person[p2]", "PERSON2", "id: [r::DB] PERSON2.ID, name: [r::DB] PERSON.NAME", w))
                        + mapping("r::M", root, firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-pure", mapping("r::M", firm(w, ", people[p2]: [r::DB]@Firm_Person2"), root, "r::Person[p2]: Pure { ~src r::Firm id: $src.id }")},
                {"pin-off-table", mapping("r::M", firm(w, ", people[p2]: [r::DB]@Firm_Person"), root, p2)},
                {"pin-unknown-join", mapping("r::M", firm(w, ", people[p2]: [r::DB]@Nope"), root, p2)},
                {"pin-chain-unknown-join", mapping("r::M", firm(w, ", people[p1]: [r::DB]@Firm_Link > @Nope, people[p2]: [r::DB]@Firm_Link > @Link_Person2"), p1, p2, union)},
                {"route-over-view", mapping("r::M", firm(w, ", people[p1]: [r::DB]@Firm_People, people[p2]: [r::DB]@Firm_Person2"),
                        set("r::Person[p1]", "PEOPLE", "id: [r::DB] PEOPLE.ID, name: [r::DB] PEOPLE.NAME", w), p2, union)},
                {"embedded-routes", mapping("r::M", addr(w), set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr, away ( name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr )", w))},
                {"embedded-routes-two-sets", mapping("r::M", addr(w), set("r::Addr[addr2]", "ADDR", "id: [r::DB] ADDR.ID", w), set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, home[addr2]: [r::DB]@Firm_Addr, away ( name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr )", w))},
                {"otherwise-route", mapping("r::M", addr(w), set("r::Addr[addr2]", "ADDR", "id: [r::DB] ADDR.ID, city: [r::DB] ADDR.CITY", w), set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, home ( city: [r::DB] FIRM.NAME ) Otherwise ( [addr2]: [r::DB]@Firm_Addr )", w))},
                {"otherwise-route-unknown", mapping("r::M", addr(w), set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, home ( city: [r::DB] FIRM.NAME ) Otherwise ( [nope]: [r::DB]@Firm_Addr )", w))},
                {"inline-route", mapping("r::M", addr(w), set("*r::Site[site]", "FIRM", "name: [r::DB] FIRM.NAME, away () Inline [block]", w),
                        set("*r::Block[block]", "FIRM", "name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr", w))},
                {"inline-unknown", mapping("r::M", addr(w), set("*r::Site[site]", "FIRM", "name: [r::DB] FIRM.NAME, away () Inline [nope]", w))},
                {"grouped-route", mapping("r::M", addr(w), set("*r::Site[site]", "FIRM", "name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr", w)
                        .replace("Relational { ", "Relational { ~groupBy ( [r::DB] FIRM.NAME ) "))},
                {"embedded-pin-subclass", mapping("r::M", emp, set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, away ( name: [r::DB] FIRM.NAME, owner[emp]: [r::DB]@Firm_Person2 )", w))},
                {"embedded-pin-and-line", mapping("r::M", emp, root, set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, away ( name: [r::DB] FIRM.NAME, owner[emp]: [r::DB]@Firm_Person2 ), owner: [r::DB]@Firm_Person", w))},
                {"embedded-routes-extended", mapping("r::M", addr(w), set("r::Addr[addr2]", "ADDR", "id: [r::DB] ADDR.ID", w), set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, home[addr2]: [r::DB]@Firm_Addr, away ( name: [r::DB] FIRM.NAME, home[addr]: [r::DB]@Firm_Addr )", w),
                        "r::Site[more] extends [site]: Relational { }", "r::Site[most] extends [site]: Relational { name: [r::DB] FIRM.NAME }")},
                {"otherwise-pin-subclass", mapping("r::M", emp, "*r::Person: " + INHERIT, set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, owner ( name: [r::DB] FIRM.NAME ) Otherwise ( [emp]: [r::DB]@Firm_Person2 )", w))},
                {"otherwise-beside-line", mapping("r::M", emp, root, p2, set("*r::Site[site]", "FIRM",
                        "name: [r::DB] FIRM.NAME, owner ( name: [r::DB] FIRM.NAME ) Otherwise ( [p2]: [r::DB]@Firm_Person2 ), owner[person]: [r::DB]@Firm_Person", w))},
                {"inline-cycle", mapping("r::M", firm(w, ""), set("*r::Node[node]", "FIRM", "id: [r::DB] FIRM.ID, next () Inline [node]", w))},
                {"inline-cycle-route", mapping("r::M", firm(w, ""), set("*r::Node[node]", "PERSON",
                        "id: [r::DB] PERSON.ID, firm[firm]: [r::DB]@Firm_Person, next () Inline [node]", w))},
                {"inline-cycle-two", mapping("r::M", firm(w, ""), set("*r::Node[node]", "PERSON", "id: [r::DB] PERSON.ID, next () Inline [node2]", w),
                        set("r::Node[node2]", "PERSON", "id: [r::DB] PERSON.ID, firm[firm]: [r::DB]@Firm_Person, next () Inline [node]", w))},
                {"inline-route-subclass-beside-root", mapping("r::M", root, emp, set("*r::Site[site]", "FIRM", "name: [r::DB] FIRM.NAME, away () Inline [block]", w),
                        set("*r::Block[block]", "FIRM", "name: [r::DB] FIRM.NAME, owner[person]: [r::DB]@Firm_Person, owner[emp]: [r::DB]@Firm_Person2", w))},
                {"inline-route-subclass-beside-unnamed", mapping("r::M", root, emp, set("*r::Site[site]", "FIRM", "name: [r::DB] FIRM.NAME, away () Inline [block]", w),
                        set("*r::Block[block]", "FIRM", "name: [r::DB] FIRM.NAME, owner[emp]: [r::DB]@Firm_Person2, owner: [r::DB]@Firm_Person", w))},
                {"subclass-beside-root", mapping("r::M", root, emp, firm(w, ", people[emp]: [r::DB]@Firm_Person2, people[person]: [r::DB]@Firm_Person"))},
                {"root-beside-subclass", mapping("r::M", root, emp, firm(w, ", people[person]: [r::DB]@Firm_Person, people[emp]: [r::DB]@Firm_Person2"))},
                {"subclass-beside-unnamed", mapping("r::M", root, emp, firm(w, ", people[emp]: [r::DB]@Firm_Person2, people: [r::DB]@Firm_Person"))},
                {"unnamed-beside-subclass", mapping("r::M", root, emp, firm(w, ", people: [r::DB]@Firm_Person, people[emp]: [r::DB]@Firm_Person2"))},
                {"unnamed-beside-subclass-no-root", mapping("r::M", emp, firm(w, ", people: [r::DB]@Firm_Person, people[emp]: [r::DB]@Firm_Person2"))},
                {"subclass-beside-unnamed-no-root", mapping("r::M", emp, firm(w, ", people[emp]: [r::DB]@Firm_Person2, people: [r::DB]@Firm_Person"))},
                {"unnamed-beside-subclass-no-root-chain", mapping("r::M", emp, firm(w, ", people: [r::DB]@Firm_Link > @Link_Person, people[emp]: [r::DB]@Firm_Link > @Link_Person2"))},
                {"unnamed-beside-default", mapping("r::M", person("*r::Person", "PERSON", w, ""), p2, firm(w, ", people: [r::DB]@Firm_Person, people[p2]: [r::DB]@Firm_Person2"))},
                {"unnamed-beside-other", mapping("r::M", root, p2, firm(w, ", people: [r::DB]@Firm_Person, people[p2]: [r::DB]@Firm_Person2"))},
                {"dead-beside-member", mapping("r::M", p1, p2, p3, union, firm(w, ", people[p3]: [r::DB]@Firm_Person3, people[p1]: [r::DB]@Firm_Person"))},
                {"member-beside-dead", mapping("r::M", p1, p2, p3, union, firm(w, ", people[p1]: [r::DB]@Firm_Person, people[p3]: [r::DB]@Firm_Person3"))},
                {"all-dead", mapping("r::M", p1, p2, p3, "*r::Person: " + UNION + "p2) }", firm(w, ", people[p1]: [r::DB]@Firm_Person, people[p3]: [r::DB]@Firm_Person3"))},
                {"dead-subclass-beside-member", mapping("r::M", emp, person("r::Employee[emp2]", "PERSON", w, ""),
                        "*r::Person: " + UNION + "emp) }", firm(w, ", people[emp2]: [r::DB]@Firm_Person, people[emp]: [r::DB]@Firm_Person2"))},
                {"member-beside-dead-subclass", mapping("r::M", emp, person("r::Employee[emp2]", "PERSON", w, ""),
                        "*r::Person: " + UNION + "emp) }", firm(w, ", people[emp]: [r::DB]@Firm_Person2, people[emp2]: [r::DB]@Firm_Person"))},
                {"dead-subclass-chain-beside-member", mapping("r::M", emp, person("r::Employee[emp2]", "PERSON", w, ""),
                        "*r::Person: " + UNION + "emp) }", firm(w, ", people[emp2]: [r::DB]@Firm_Link > @Link_Person, people[emp]: [r::DB]@Firm_Person2"))},
                {"pinned-union", mapping("r::M", p1, p2, "*r::Person[all]: " + UNION + "p1, p2) }", firm(w, ", people[all]: [r::DB]@Firm_Person"))},
                {"grouped-routes", mapping("r::M", p1, p2, union, set("*r::Firm[firm]", "FIRM", "id: [r::DB] FIRM.ID" + routes, w)
                        .replace("Relational { ", "Relational { ~groupBy ( [r::DB] FIRM.ID ) "))},
                {"union-func-member", mapping("r::M", p1, people(), "*r::Person: " + UNION + "p1, pf) }",
                        firm(w, ", people[p1]: [r::DB]@Firm_Person, people[pf]: [r::DB]@Firm_Person2"))},
                {"union-func-member-chain", mapping("r::M", p1, people(), "*r::Person: " + UNION + "p1, pf) }",
                        firm(w, ", people[p1]: [r::DB]@Firm_Person, people[pf]: [r::DB]@Firm_Link > @Link_Person2"))},
                {"pin-func", mapping("r::M", root, people(), firm(w, ", people[pf]: [r::DB]@Firm_Person2"))},
                {"pin-included-deep", mapping("r::Base", root, p2) + mapping("r::Other", "include r::Base")
                        + mapping("r::M", "include r::Other", firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"pin-included-twice", mapping("r::Base", root, p2) + mapping("r::Other", "include r::Base")
                        + mapping("r::M", "include r::Base", "include r::Other", firm(w, ", people[p2]: [r::DB]@Firm_Person2"))},
                {"union-included-stack", mapping("r::Base", p1, p2) + mapping("r::Other", "include r::Base", p3)
                        + mapping("r::M", "include r::Other", union3, firm(w, routes))},
                {"inheritance-included-stack", mapping("r::Base", emp, person("*r::Manager[man]", "PERSON", w, ", team: [r::DB] PERSON.LEVEL"))
                        + mapping("r::M", "include r::Base", "*r::Person: " + INHERIT, firm(w, ", people[emp]: [r::DB]@Firm_Person2, people[man]: [r::DB]@Firm_Person"))},
                {"association-other-sets", mapping("r::M", firm(w, ""), root, p2,
                        assoc("r::FirmPeople", "people[firm, p2]: [r::DB]@Firm_Person2, firm[p2, firm]: [r::DB]@Firm_Person2"))},
                {"association-no-end", mapping("r::M", firm(w, ""),
                        assoc("r::FirmPeople", "people[firm, p2]: [r::DB]@Firm_Person2, firm[p2, firm]: [r::DB]@Firm_Person2"))},
                {"association-no-end-chain", mapping("r::M", firm(w, ""),
                        assoc("r::FirmPeople", "people[firm, p2]: [r::DB]@Firm_Link > @Link_Person2, firm[p2, firm]: [r::DB]@Link_Person2 > @Firm_Link"))},
                {"association-neither-end", mapping("r::M", addr(w),
                        assoc("r::FirmPeople", "people[firm, p2]: [r::DB]@Firm_Person2, firm[p2, firm]: [r::DB]@Firm_Person2"))},
                {"association-embedded-end", mapping("r::M",
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, firm ( name: [r::DB] PERSON.NAME ), addr ( city: [r::DB] PERSON.NAME )", w),
                        assoc("r::FirmPeople", "people[person_firm, person]: [r::DB]@Firm_Person, firm[person, person_firm]: [r::DB]@Firm_Person"))},
                {"association-embedded-end-self", mapping("r::M",
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, firm ( name: [r::DB] PERSON.NAME )", w),
                        assoc("r::FirmPeople", "people[person_firm, person]: [r::DB]@Boss, firm[person, person_firm]: [r::DB]@Boss"))},
                {"association-end-two-tables", mapping("r::M", firm(w, ""),
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, name: [r::DB] PERSON2.NAME", w),
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, firm[person, firm]: [r::DB]@Firm_Person"))},
                {"association-included-chain", mapping("r::Base", firm(w, ""), root) + mapping("r::M", "include r::Base",
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Link > @Link_Person, firm[person, firm]: [r::DB]@Link_Person > @Firm_Link"))},
                {"association-included-chain-extends", mapping("r::Base", firm(w, ""), root,
                        "r::Person[more] extends [person]: Relational { name: [r::DB] PERSON.NAME }") + mapping("r::M", "include r::Base",
                        assoc("r::FirmPeople", "people[firm, more]: [r::DB]@Firm_Link > @Link_Person, firm[more, firm]: [r::DB]@Link_Person > @Firm_Link"))},
                {"association-unknown", mapping("r::M", firm(w, routes), p1, p2, union,
                        assoc("r::Nope", "people[firm, p1]: [r::DB]@Firm_Person"))},
                {"association-unknown-included", mapping("r::Base", firm(w, routes), p1, p2,
                        assoc("r::Nope", "people[firm, p1]: [r::DB]@Firm_Person")) + mapping("r::M", "include r::Base", union)},
                {"association-self", mapping("r::M", root, assoc("r::Managed", "boss[person, person]: [r::DB]@Boss, managed[person, person]: [r::DB]@Boss"))},
                {"cross-store", mapping("r::M", firm(w, ""), person("*r::Person[person]", "PERSON", w, ", +firmId: Integer[0..1]: [r::DB] PERSON.FIRM_ID"),
                        "r::FirmPeople: XStore { firm[person, firm]: $this.firmId == $that.id, people[firm, person]: $this.id == $that.firmId }")},
                {"cross-store-other-set", mapping("r::M", firm(w, ""), root, person("r::Person[p2]", "PERSON2", w, ", +firmId: Integer[0..1]: [r::DB] PERSON2.FIRM_ID"),
                        "r::FirmPeople: XStore { firm[p2, firm]: $this.firmId == $that.id, people[firm, p2]: $this.id == $that.firmId }")},
                {"cross-store-two-tables", mapping("r::M", firm(w, ""),
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, name: [r::DB] PERSON2.NAME, +firmId: Integer[0..1]: [r::DB] PERSON.FIRM_ID", w),
                        "r::FirmPeople: XStore { firm[person, firm]: $this.firmId == $that.id, people[firm, person]: $this.id == $that.firmId }")},
                {"cross-store-no-set", mapping("r::M", firm(w, ""),
                        "r::FirmPeople: XStore { firm[person, firm]: $this.id == $that.id, people[firm, person]: $this.id == $that.id }")},
                {"cross-store-included", mapping("r::Base", firm(w, ""), person("*r::Person[person]", "PERSON", w, ", +firmId: Integer[0..1]: [r::DB] PERSON.FIRM_ID"))
                        + mapping("r::M", "include r::Base",
                        "r::FirmPeople: XStore { firm[person, firm]: $this.firmId == $that.id, people[firm, person]: $this.id == $that.firmId }")},
                {"model-join", mapping("r::M", firm(w, ""), root, "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"model-join-two-tables", mapping("r::M", firm(w, ""),
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, name: [r::DB] PERSON2.NAME", w),
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"model-join-nested", mapping("r::M", firm(w, ""), root, addr(w),
                        "r::PersonAddr: ModelJoin { {person: r::Person[1], addr: r::Addr[1]|$person.id == $addr.id} }",
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.name == $people.addr.city} }")},
                {"model-join-no-set", mapping("r::M", firm(w, ""), "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"model-join-pure-set", mapping("r::M", firm(w, ""), "*r::Person[person]: Pure { ~src r::Firm id: $src.id, name: $src.name }",
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"chains-one-no-database", mapping("r::M", p1, p2, union, firm(w, ", people[p1]: @Firm_Link > @Link_Person, people[p2]: [r::DB]@Firm_Link > @Link_Person2"))},
                {"association-no-database", mapping("r::M", firm(w, ""), root,
                        assoc("r::FirmPeople", "people[firm, person]: @Firm_Person, firm[person, firm]: @Firm_Person"))},
                {"association-no-ids", mapping("r::M", set("*r::Firm", "FIRM", "id: [r::DB] FIRM.ID", w), set("*r::Person", "PERSON", "id: [r::DB] PERSON.ID", w),
                        assoc("r::FirmPeople", "people: [r::DB]@Firm_Person, firm: [r::DB]@Firm_Person"))},
                {"association-no-ids-chain", mapping("r::M", set("*r::Firm", "FIRM", "id: [r::DB] FIRM.ID", w), set("*r::Person", "PERSON", "id: [r::DB] PERSON.ID", w),
                        assoc("r::FirmPeople", "people: [r::DB]@Firm_Link > @Link_Person, firm: [r::DB]@Link_Person > @Firm_Link"))},
                {"association-default-not-root", mapping("r::M", firm(w, ""), set("r::Person", "PERSON2", "id: [r::DB] PERSON2.ID", w), root,
                        assoc("r::FirmPeople", "people: [r::DB]@Firm_Person2, firm: [r::DB]@Firm_Person2"))},
                {"association-second-join-unknown", mapping("r::M", firm(w, ""), root,
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, firm[person, firm]: [r::DB]@Link_Person > @Nope"))},
                {"association-unknown-property", mapping("r::M", firm(w, ""), root,
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, nope[person, firm]: [r::DB]@Firm_Person"))},
                {"association-distinct", mapping("r::M", set("*r::Firm[firm]", "FIRM", "name: [r::DB] FIRM.NAME", w).replace("Relational { ", "Relational { ~distinct "), root, p2,
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, people[firm, p2]: [r::DB]@Firm_Person2, firm[person, firm]: [r::DB]@Firm_Person"))},
                {"association-distinct-included", mapping("r::Base", root, assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, firm[person, firm]: [r::DB]@Firm_Person"))
                        + mapping("r::M", "include r::Base", set("*r::Firm[firm]", "FIRM", "name: [r::DB] FIRM.NAME", w).replace("Relational { ", "Relational { ~distinct "))},
                {"association-as-a-line-too", mapping("r::M", firm(w, ", people[person]: [r::DB]@Firm_Person"), root,
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Person, firm[person, firm]: [r::DB]@Firm_Person"))},
                {"association-as-a-chain-too", mapping("r::M", firm(w, ", people[person]: [r::DB]@Firm_Link > @Link_Person"), root,
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_Link > @Link_Person, firm[person, firm]: [r::DB]@Link_Person > @Firm_Link"))},
                {"association-over-a-view", mapping("r::M", firm(w, ""), set("*r::Person[person]", "PEOPLE", "id: [r::DB] PEOPLE.ID, name: [r::DB] PEOPLE.NAME", w),
                        assoc("r::FirmPeople", "people[firm, person]: [r::DB]@Firm_People, firm[person, firm]: [r::DB]@Firm_People"))},
                {"association-implies-a-set", mapping("r::M", firm(w, ""), emp,
                        assoc("r::FirmPeople", "people[firm, emp]: [r::DB]@Firm_Person2, firm[emp, firm]: [r::DB]@Firm_Person2"))},
                {"cross-store-first-set-no-table", mapping("r::M", firm(w, ""), set("r::Person[bare]", "PERSON", "addr: [r::DB]@Person_Addr", w), addr(w), root,
                        "r::FirmPeople: XStore { firm[person, firm]: $this.id == $that.id, people[firm, person]: $this.id == $that.id }")},
                {"cross-store-no-ids", mapping("r::M", firm(w, ""), p2, root,
                        "r::FirmPeople: XStore { firm: $this.id == $that.id, people: $this.id == $that.id }")},
                {"cross-store-func", mapping("r::M", firm(w, ""), people(),
                        "r::FirmPeople: XStore { firm[pf, firm]: $this.id == $that.id, people[firm, pf]: $this.id == $that.id }")},
                {"cross-store-func-unknown", mapping("r::M", firm(w, ""), people().replace("r::people()", "r::nope()"),
                        "r::FirmPeople: XStore { firm[pf, firm]: $this.id == $that.id, people[firm, pf]: $this.id == $that.id }")},
                {"cross-store-func-included-unknown", mapping("r::Base", people().replace("r::people()", "r::nope()")) + mapping("r::M", "include r::Base", firm(w, ""),
                        "r::FirmPeople: XStore { firm[pf, firm]: $this.id == $that.id, people[firm, pf]: $this.id == $that.id }")},
                {"cross-store-pure", mapping("r::M", firm(w, ""), "*r::Person[person]: Pure { ~src r::Firm id: $src.id, name: $src.name, +key: Integer[1]: $src.id }",
                        "r::FirmPeople: XStore { firm[person, firm]: $this.key == $that.id, people[firm, person]: $this.id == $that.key }")},
                {"cross-store-over-a-view", mapping("r::M", firm(w, ""), set("*r::Person[person]", "PEOPLE", "id: [r::DB] PEOPLE.ID, name: [r::DB] PEOPLE.NAME", w),
                        "r::FirmPeople: XStore { firm[person, firm]: $this.id == $that.id, people[firm, person]: $this.id == $that.id }")},
                {"cross-store-neither-end", mapping("r::M", addr(w),
                        "r::FirmPeople: XStore { firm[person, firm]: $this.id == $that.id, people[firm, person]: $this.id == $that.id }")},
                {"cross-store-set-unknown", mapping("r::M", firm(w, ""), root,
                        "r::FirmPeople: XStore { firm[nope, firm]: $this.id == $that.id, people[firm, nope]: $this.id == $that.id }")},
                {"cross-store-included-store", mapping("r::Base", firm(w, ""), root) + mapping("r::M", "include r::Base[r::DB->r::DB3]",
                        "r::FirmPeople: XStore { firm[person, firm]: $this.id == $that.id, people[firm, person]: $this.id == $that.id }")},
                {"model-join-func", mapping("r::M", firm(w, ""), people(), "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"model-join-nested-no-join", mapping("r::M", firm(w, ""), root, addr(w),
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.name == $people.addr.city} }")},
                {"model-join-nested-no-set", mapping("r::M", firm(w, ""), root,
                        "r::PersonAddr: ModelJoin { {person: r::Person[1], addr: r::Addr[1]|$person.id == $addr.id} }",
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.name == $people.addr.city} }")},
                {"model-join-nested-no-property", mapping("r::M", firm(w, ""), root, addr(w),
                        "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.name == $people.nope.city} }")},
                {"model-join-one-parameter", mapping("r::M", firm(w, ""), root, "r::FirmPeople: ModelJoin { {firm: r::Firm[1]|$firm.id == 1} }")},
                {"model-join-neither-end-two-tables", mapping("r::M", addr(w), "r::FirmPeople: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"model-join-unknown", mapping("r::M", firm(w, ""), root, "r::Nope: ModelJoin { {firm: r::Firm[1], people: r::Person[1]|$firm.id == $people.id} }")},
                {"implied-ancestor", mapping("r::M", root, set("*r::Employee[emp]", "PERSON", "level: [r::DB] PERSON.LEVEL", w))},
                {"implied-ancestor-other-table", mapping("r::M", root, set("*r::Employee[emp]", "PERSON2", "level: [r::DB] PERSON2.LEVEL", w))},
                {"implied-ancestor-two", mapping("r::M", root, set("r::Person[again]", "PERSON", "id: [r::DB] PERSON.ID", w),
                        set("*r::Employee[emp]", "PERSON", "level: [r::DB] PERSON.LEVEL", w))},
                {"implied-ancestor-farther", mapping("r::M", root, set("*r::Employee[emp]", "PERSON2", "level: [r::DB] PERSON2.LEVEL", w),
                        set("*r::Manager[man]", "PERSON", "team: [r::DB] PERSON.LEVEL", w))},
                {"implied-ancestor-two-tables", mapping("r::M",
                        set("*r::Person[person]", "PERSON", "id: [r::DB] PERSON.ID, name: [r::DB] PERSON2.NAME", w),
                        set("*r::Employee[emp]", "PERSON", "level: [r::DB] PERSON.LEVEL", w))},
                {"implied-child-two-tables", mapping("r::M", root,
                        set("*r::Employee[emp]", "PERSON", "level: [r::DB] PERSON.LEVEL, name: [r::DB] PERSON2.NAME", w))},
                {"implied-child-no-column", mapping("r::M", root, addr(w),
                        set("*r::Employee[emp]", "PERSON", "addr: [r::DB]@Person_Addr", w))},
                {"inheritance-routes", mapping("r::M", firm(w, ", people[emp]: [r::DB]@Firm_Person2"), emp, "*r::Person: " + INHERIT)},
                {"inheritance-included", mapping("r::Base", emp) + mapping("r::M", "include r::Base", firm(w, ", people[emp]: [r::DB]@Firm_Person2"), "*r::Person: " + INHERIT)},
                {"inheritance-two-tables", mapping("r::M", firm(w, ", people: [r::DB]@Firm_Person2"),
                        set("*r::Employee[emp]", "PERSON2", "id: [r::DB] PERSON2.ID, level: [r::DB] PERSON.LEVEL", w), "*r::Person: " + INHERIT)},
                {"aggregate", mapping("r::M", aggregate(w, "id: [r::DB] PERSON2.ID, name: [r::DB] PERSON2.NAME"))},
                {"aggregate-route", mapping("r::M", firm(w, ""), p1, p2, aggregate(w, "id: [r::DB] PERSON2.ID, name: [r::DB] PERSON2.NAME, addr[addr]: [r::DB]@Person2_Addr"), addr(w))},
                {"aggregate-two-tables", mapping("r::M", aggregate(w, "id: [r::DB] PERSON2.ID, name: [r::DB] PERSON.NAME"))},
                {"aggregate-no-column", mapping("r::M", addr(w), aggregate(w, "addr[addr]: [r::DB]@Person2_Addr"))},
                {"aggregate-unknown-property", mapping("r::M", aggregate(w, "id: [r::DB] PERSON2.ID, nope: [r::DB] PERSON2.NAME"))},
            };
            for (String[] c : cases) {
                to.println("== " + c[0] + as);
                Fingerprint.answer(HEAD + c[1], to);
                Fingerprint.functions(HEAD + c[1], "r::", java.util.List.of("r::Another", "r::Base", "r::M", "r::Other"), to);
            }
        }
    }

    static String people() {
        return "r::Person[pf]: Relation { ~func r::people():Relation<Any>[1] id: ID, name: NAME }";
    }

    static String aggregate(boolean w, String view) {
        return "*r::Person[agg]: AggregationAware { Views: [ ( ~modelOperation: { ~canAggregate true, ~groupByFunctions ( $this.id, $this.name ),"
                + " ~aggregateValues ( ( ~mapFn: $this.id, ~aggregateFn: $mapped->sum() ) ) }, ~aggregateMapping: Relational { "
                + (w ? "~mainTable [r::DB] PERSON2 " : "") + view + " } ) ], ~mainMapping: Relational { "
                + (w ? "~mainTable [r::DB] PERSON " : "") + "id: [r::DB] PERSON.ID, name: [r::DB] PERSON.NAME } }";
    }
}
