// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static com.legend.testbackend.Fixture.cells;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A query over classes mapped model-to-model answers what it answers where the same classes are mapped straight onto
 *  the tables, whichever way it navigates, and whether one mapping includes both layers or a chain of mappings gives
 *  the second. The tables, the raw classes and the model's classes use the same names for different things
 *  ({@code name}, {@code code} and {@code tag} turn by one place from each layer to the next, and so do the
 *  navigations), so whatever is read by its name and not through its transform answers wrongly here. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ModelToModelNavigationTest {

    private static final String MODEL = """
            ###Pure
            Class raw::Person
            {
                name: String[1]; code: String[1]; tag: String[1]; age: Integer[1];
                home: raw::City[0..1]; work: raw::City[0..1]; born: raw::City[0..1]; address: raw::Address[1];
            }
            Class raw::Address { name: String[1]; code: String[1]; city: raw::City[0..1]; }
            Class raw::City
            {
                name: String[1]; code: String[1]; tag: String[1]; size: Integer[1];
                country: raw::Country[0..1]; land: raw::Country[0..1]; realm: raw::Country[0..1];
                folk: raw::Person[*]; staff: raw::Person[*]; natives: raw::Person[*];
            }
            Class raw::BigCity { name: String[1]; code: String[1]; tag: String[1]; land: raw::Country[0..1]; }
            Class raw::Country { name: String[1]; code: String[1]; tag: String[1]; cities: raw::City[*]; towns: raw::City[*]; ports: raw::City[*]; }
            Class raw::Shape { name: String[1]; code: String[1]; tag: String[1]; owner: raw::Person[0..1]; }
            Class <<temporal.businesstemporal>> raw::Product { name: String[1]; code: String[1]; tag: String[1]; }
            Class raw::Order { id: Integer[1]; product: raw::Product[0..1]; buyer: raw::Person[0..1]; big: raw::BigCity[0..1]; }
            Association raw::Club { club: raw::City[0..1]; members: raw::Person[*]; }

            Class model::Person
            {
                name: String[1]; code: String[1]; tag: String[1]; age: Integer[1];
                home: model::City[0..1]; work: model::City[0..1]; born: model::City[0..1];
                again: model::City[0..1]; other: model::City[0..1];
                homeName: String[0..1]; homeland: model::Country[0..1]; address: model::Address[1]; card: model::Card[1];
                badge: model::Badge[1];
                full() { $this.name + '/' + $this.code }: String[1];
                homeCountry() { $this.home.country.name }: String[0..1];
            }
            Class model::Address { name: String[1]; code: String[1]; city: model::City[0..1]; }
            Class model::Card { name: String[1]; place: model::City[0..1]; }
            Class model::Badge { name: String[1]; age: Integer[1]; }
            Class model::Adult { name: String[1]; code: String[1]; tag: String[1]; age: Integer[1]; }
            Class model::City
            {
                name: String[1]; code: String[1]; tag: String[1]; size: Integer[1];
                country: model::Country[0..1]; land: model::Country[0..1]; realm: model::Country[0..1];
                folk: model::Person[*]; staff: model::Person[*]; natives: model::Person[*]; adults: model::Adult[*];
            }
            Class model::BigCity { name: String[1]; code: String[1]; tag: String[1]; land: model::Country[0..1]; }
            Class model::Country { name: String[1]; code: String[1]; tag: String[1]; cities: model::City[*]; towns: model::City[*]; ports: model::City[*]; }
            Class model::Shape { name: String[1]; code: String[1]; tag: String[1]; owner: model::Person[0..1]; }
            Class <<temporal.businesstemporal>> model::Product { name: String[1]; code: String[1]; tag: String[1]; }
            Class model::Order { id: Integer[1]; product: model::Product[0..1]; buyer: model::Person[0..1]; big: model::BigCity[0..1]; }
            Association model::Employment { employer: model::City[0..1]; employees: model::Person[*]; }
            Association model::Club { club: model::City[0..1]; members: model::Person[*]; }

            Class top::Person { name: String[1]; code: String[1]; tag: String[1]; age: Integer[1]; home: top::City[0..1]; work: top::City[0..1]; born: top::City[0..1]; }
            Class top::City { name: String[1]; code: String[1]; tag: String[1]; folk: top::Person[*]; staff: top::Person[*]; natives: top::Person[*]; }

            ###Relational
            Database store::DB
            (
                Table PERSON (id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20), age INT, home INT, work INT, born INT)
                Table CITY (id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20), size INT, country INT, land INT, realm INT)
                Table COUNTRY (id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20))
                Table SQUARE (id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20), owner INT)
                Table CIRCLE (id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20), owner INT)
                Table PRODUCT
                (
                    milestoning ( business(BUS_FROM = from_d, BUS_THRU = thru_d) )
                    id INT PRIMARY KEY, name VARCHAR(20), code VARCHAR(20), tag VARCHAR(20), from_d DATE PRIMARY KEY, thru_d DATE
                )
                Table ORDERS (id INT PRIMARY KEY, product INT, buyer INT, city INT)
                Filter Grown(PERSON.age > 25)
                Filter Big(CITY.size > 20)
                Join Home(PERSON.home = CITY.id)
                Join Work(PERSON.work = CITY.id)
                Join Born(PERSON.born = CITY.id)
                Join Country(CITY.country = COUNTRY.id)
                Join Land(CITY.land = COUNTRY.id)
                Join Realm(CITY.realm = COUNTRY.id)
                Join SquareOwner(SQUARE.owner = PERSON.id)
                Join CircleOwner(CIRCLE.owner = PERSON.id)
                Join OrderProduct(ORDERS.product = PRODUCT.id)
                Join OrderBuyer(ORDERS.buyer = PERSON.id)
                Join OrderCity(ORDERS.city = CITY.id)
            )

            ###Mapping
            Mapping raw::Mapping
            (
                raw::Person: Relational
                {
                    name: [store::DB] PERSON.code, code: [store::DB] PERSON.tag, tag: [store::DB] PERSON.name, age: [store::DB] PERSON.age,
                    home: [store::DB] @Work, work: [store::DB] @Born, born: [store::DB] @Home,
                    address ( name: [store::DB] PERSON.code, code: [store::DB] PERSON.tag, city: [store::DB] @Home )
                }
                raw::City: Relational
                {
                    name: [store::DB] CITY.code, code: [store::DB] CITY.tag, tag: [store::DB] CITY.name, size: [store::DB] CITY.size,
                    country: [store::DB] @Land, land: [store::DB] @Realm, realm: [store::DB] @Country,
                    folk: [store::DB] @Work, staff: [store::DB] @Born, natives: [store::DB] @Home
                }
                raw::BigCity: Relational { ~filter [store::DB] Big name: [store::DB] CITY.code, code: [store::DB] CITY.tag, tag: [store::DB] CITY.name, land: [store::DB] @Realm }
                raw::Country: Relational
                {
                    name: [store::DB] COUNTRY.code, code: [store::DB] COUNTRY.tag, tag: [store::DB] COUNTRY.name,
                    cities: [store::DB] @Land, towns: [store::DB] @Realm, ports: [store::DB] @Country
                }
                *raw::Shape: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(square, circle) }
                raw::Shape[square]: Relational { name: [store::DB] SQUARE.code, code: [store::DB] SQUARE.tag, tag: [store::DB] SQUARE.name, owner: [store::DB] @SquareOwner }
                raw::Shape[circle]: Relational { name: [store::DB] CIRCLE.code, code: [store::DB] CIRCLE.tag, tag: [store::DB] CIRCLE.name, owner: [store::DB] @CircleOwner }
                raw::Product: Relational { name: [store::DB] PRODUCT.code, code: [store::DB] PRODUCT.tag, tag: [store::DB] PRODUCT.name }
                raw::Order: Relational { id: [store::DB] ORDERS.id, product: [store::DB] @OrderProduct, buyer: [store::DB] @OrderBuyer, big: [store::DB] @OrderCity }
                raw::Club: Relational { AssociationMapping ( club[raw_Person, raw_City]: [store::DB] @Born, members[raw_City, raw_Person]: [store::DB] @Born ) }
            )
            Mapping model::Mapping
            (
                model::Person: Pure
                {
                    ~src raw::Person
                    name: $src.code, code: $src.tag, tag: $src.name, age: $src.age,
                    home: $src.work, work: $src.born, born: $src.home, again: $src.work, other[turned]: $src.work,
                    homeName: $src.work.code, homeland: $src.work.land, address: $src.address, card: $src, badge[second]: $src,
                    employer: $src.home, club: $src.club
                }
                model::Address: Pure { ~src raw::Address name: $src.code, code: $src.name, city: $src.city }
                model::Card: Pure { ~src raw::Person name: $src.code, place: $src.work }
                *model::Badge[first]: Pure { ~src raw::Person name: $src.name, age: 0 }
                model::Badge[second]: Pure { ~src raw::Person name: $src.tag, age: $src.age }
                model::Adult: Pure { ~src raw::Person ~filter $src.age > 25 name: $src.code, code: $src.tag, tag: $src.name, age: $src.age }
                *model::City: Pure
                {
                    ~src raw::City
                    name: $src.code, code: $src.tag, tag: $src.name, size: $src.size,
                    country: $src.land, land: $src.realm, realm: $src.country,
                    folk: $src.staff, staff: $src.natives, natives: $src.folk, adults: $src.staff,
                    employees: $src.folk, members: $src.members
                }
                model::City[turned]: Pure
                {
                    ~src raw::City
                    name: $src.tag, code: $src.name, tag: $src.code, size: $src.size,
                    country: $src.realm, land: $src.country, realm: $src.land,
                    folk: $src.natives, staff: $src.folk, natives: $src.staff
                }
                model::BigCity: Pure { ~src raw::BigCity name: $src.code, code: $src.tag, tag: $src.name, land: $src.land }
                model::Country: Pure
                {
                    ~src raw::Country
                    name: $src.code, code: $src.tag, tag: $src.name, cities: $src.towns, towns: $src.ports, ports: $src.cities
                }
                model::Shape: Pure { ~src raw::Shape name: $src.code, code: $src.tag, tag: $src.name, owner: $src.owner }
                model::Product: Pure { ~src raw::Product name: $src.code, code: $src.tag, tag: $src.name }
                model::Order: Pure { ~src raw::Order id: $src.id, product: $src.product, buyer: $src.buyer, big: $src.big }
            )
            Mapping top::Mapping
            (
                top::Person: Pure
                {
                    ~src model::Person
                    name: $src.code, code: $src.tag, tag: $src.name, age: $src.age, home: $src.work, work: $src.born, born: $src.home
                }
                top::City: Pure
                {
                    ~src model::City
                    name: $src.code, code: $src.tag, tag: $src.name, folk: $src.staff, staff: $src.natives, natives: $src.folk
                }
            )
            Mapping direct::Mapping
            (
                model::Person: Relational
                {
                    name: [store::DB] PERSON.tag, code: [store::DB] PERSON.name, tag: [store::DB] PERSON.code, age: [store::DB] PERSON.age,
                    home: [store::DB] @Born, work: [store::DB] @Home, born: [store::DB] @Work, again: [store::DB] @Born,
                    other[model_Person, turned]: [store::DB] @Born,
                    homeName: [store::DB] @Born | CITY.tag, homeland: [store::DB] @Born > @Realm,
                    address ( name: [store::DB] PERSON.tag, code: [store::DB] PERSON.code, city: [store::DB] @Home ),
                    card ( name: [store::DB] PERSON.tag, place: [store::DB] @Born ),
                    badge ( name: [store::DB] PERSON.name, age: [store::DB] PERSON.age )
                }
                model::Adult: Relational { ~filter [store::DB] Grown name: [store::DB] PERSON.tag, code: [store::DB] PERSON.name, tag: [store::DB] PERSON.code, age: [store::DB] PERSON.age }
                *model::City: Relational
                {
                    name: [store::DB] CITY.tag, code: [store::DB] CITY.name, tag: [store::DB] CITY.code, size: [store::DB] CITY.size,
                    country: [store::DB] @Realm, land: [store::DB] @Country, realm: [store::DB] @Land,
                    folk: [store::DB] @Born, staff: [store::DB] @Home, natives: [store::DB] @Work, adults: [store::DB] @Born
                }
                model::City[turned]: Relational
                {
                    name: [store::DB] CITY.name, code: [store::DB] CITY.code, tag: [store::DB] CITY.tag, size: [store::DB] CITY.size,
                    country: [store::DB] @Country, land: [store::DB] @Land, realm: [store::DB] @Realm,
                    folk: [store::DB] @Home, staff: [store::DB] @Work, natives: [store::DB] @Born
                }
                model::BigCity: Relational { ~filter [store::DB] Big name: [store::DB] CITY.tag, code: [store::DB] CITY.name, tag: [store::DB] CITY.code, land: [store::DB] @Realm }
                model::Country: Relational
                {
                    name: [store::DB] COUNTRY.tag, code: [store::DB] COUNTRY.name, tag: [store::DB] COUNTRY.code,
                    cities: [store::DB] @Realm, towns: [store::DB] @Country, ports: [store::DB] @Land
                }
                *model::Shape: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(square, circle) }
                model::Shape[square]: Relational { name: [store::DB] SQUARE.tag, code: [store::DB] SQUARE.name, tag: [store::DB] SQUARE.code, owner: [store::DB] @SquareOwner }
                model::Shape[circle]: Relational { name: [store::DB] CIRCLE.tag, code: [store::DB] CIRCLE.name, tag: [store::DB] CIRCLE.code, owner: [store::DB] @CircleOwner }
                model::Product: Relational { name: [store::DB] PRODUCT.tag, code: [store::DB] PRODUCT.name, tag: [store::DB] PRODUCT.code }
                model::Order: Relational { id: [store::DB] ORDERS.id, product: [store::DB] @OrderProduct, buyer: [store::DB] @OrderBuyer, big: [store::DB] @OrderCity }
                model::Employment: Relational { AssociationMapping ( employer[model_Person, model_City]: [store::DB] @Work, employees[model_City, model_Person]: [store::DB] @Work ) }
                model::Club: Relational { AssociationMapping ( club[model_Person, model_City]: [store::DB] @Born, members[model_City, model_Person]: [store::DB] @Born ) }
                top::Person: Relational
                {
                    name: [store::DB] PERSON.name, code: [store::DB] PERSON.code, tag: [store::DB] PERSON.tag, age: [store::DB] PERSON.age,
                    home: [store::DB] @Home, work: [store::DB] @Work, born: [store::DB] @Born
                }
                top::City: Relational
                {
                    name: [store::DB] CITY.name, code: [store::DB] CITY.code, tag: [store::DB] CITY.tag,
                    folk: [store::DB] @Home, staff: [store::DB] @Work, natives: [store::DB] @Born
                }
            )
            Mapping model::InOne ( include model::Mapping include raw::Mapping )
            Mapping top::InOne ( include top::Mapping include model::InOne )

            ###Connection
            RelationalDatabaseConnection store::Connection { type: DuckDB; specification: DuckDB { }; auth: Test; }
            ModelChainConnection raw::Chain { mappings: [ raw::Mapping ]; }
            ModelChainConnection model::Chain { mappings: [ model::Mapping, raw::Mapping ]; }

            ###Runtime
            Runtime direct::RT { mappings: [ direct::Mapping ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime model::InOneRT { mappings: [ model::InOne ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime model::ChainRT { mappings: [ model::Mapping ]; connections: [ ModelStore: [ chain: raw::Chain ], store::DB: [ c: store::Connection ] ]; }
            Runtime top::InOneRT { mappings: [ top::InOne ]; connections: [ store::DB: [ c: store::Connection ] ]; }
            Runtime top::ChainRT { mappings: [ top::Mapping ]; connections: [ ModelStore: [ chain: model::Chain ], store::DB: [ c: store::Connection ] ]; }
            """;

    private static final Map<String, List<List<String>>> ROWS = Map.of(
            "PERSON", List.of(cells(1, "pn1", "pc1", "pt1", 10, 1, 2, 3), cells(2, "pn2", "pc2", "pt2", 20, 2, 3, 1),
                    cells(3, "pn3", "pc3", "pt3", 30, 3, null, 2), cells(4, "pn4", "pc4", "pt4", 40, null, 1, 4),
                    cells(5, "pn5", "pc5", "pt5", 50, 1, 4, null), cells(6, "pn6", "pc6", "pt6", 60, 4, 4, 1)),
            "CITY", List.of(cells(1, "cn1", "cc1", "ct1", 10, 1, 2, null), cells(2, "cn2", "cc2", "ct2", 20, null, 3, 1),
                    cells(3, "cn3", "cc3", "ct3", 30, 2, null, 3), cells(4, "cn4", "cc4", "ct4", 40, 3, 1, 2),
                    cells(5, "cn5", "cc5", "ct5", 50, 1, 1, 1)),
            "COUNTRY", List.of(cells(1, "ln1", "lc1", "lt1"), cells(2, "ln2", "lc2", "lt2"), cells(3, "ln3", "lc3", "lt3")),
            "SQUARE", List.of(cells(1, "sn1", "sc1", "st1", 1), cells(2, "sn2", "sc2", "st2", null)),
            "CIRCLE", List.of(cells(1, "on1", "oc1", "ot1", 3), cells(2, "on2", "oc2", "ot2", 2)),
            "PRODUCT", List.of(cells(1, "qn1", "qc1", "qt1", "2019-01-01", "2021-01-01"),
                    cells(1, "qn1b", "qc1b", "qt1b", "2021-01-01", "9999-12-31"),
                    cells(2, "qn2", "qc2", "qt2", "2021-01-01", "9999-12-31")),
            "ORDERS", List.of(cells(1, 1, 1, 1), cells(2, 2, 2, 3), cells(3, null, 3, 4), cells(4, 1, null, null)));

    private static final Lean.Held HELD = new Lean.Held();

    private static Sessions.Session connection;

    @BeforeAll
    static void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture stmt = Fixture.on(connection)) {
            stmt.seed(Compiler.parseModel(MODEL).elements(), ROWS);
        }
    }

    @AfterAll
    static void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }

    private static String answer(String query, String runtime) {
        Lean.Result result = HELD.run(MODEL, query, runtime, connection);
        return query.contains("->serialize(") ? result.json()
                : result.rows().stream().map(String::valueOf).sorted().toList().toString();
    }

    private static String fetch(String cls, String tree) {
        return cls + ".all()->graphFetch(#{ " + cls + " { " + tree + " } }#)->serialize(#{ " + cls + " { " + tree
                + " } }#)";
    }

    private static void asDirect(String... queries) {
        for (String query : queries) {
            String direct = assertDoesNotThrow(() -> answer(query, "direct::RT"), query);
            assertFalse(direct.equals("[]"), query);
            String layer = query.startsWith("top::") ? "top" : "model";
            for (String runtime : List.of(layer + "::InOneRT", layer + "::ChainRT")) {
                assertEquals(direct, assertDoesNotThrow(() -> answer(query, runtime), runtime + ": " + query),
                        runtime + ": " + query);
            }
        }
    }

    @Test
    void whatAProjectionReadsBehindANavigation() {
        asDirect("model::Person.all()->project(~[a: x | $x.name, b: x | $x.code, c: x | $x.tag])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name, c: x | $x.work.code, d: x | $x.born.tag])",
                "model::Person.all()->project([x | $x.name, x | $x.home.country.name], ['a', 'b'])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.country.name, c: x | $x.home.land.code])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.country.cities.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.folk.code])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home->toOne().country->toOne().name])",
                "model::Person.all()->map(x | $x.home.name)",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.work.country.code])",
                "model::Country.all()->project(~[a: x | $x.name, b: x | $x.cities.folk.home.country.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->map(p | $p.name + '-' + $p.code)])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->map(p | $p.work.name)])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->filter(p | $p.age > 15).name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->filter(p | $p.work.name == 'ct1').name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->filter(p | $p.age > 15).work.name])",
                "model::Country.all()->project(~[a: x | $x.name, b: x | $x.cities->filter(c | $c.country.name == 'lt1').folk.name])",
                "model::Shape.all()->project(~[a: x | $x.name, b: x | $x.owner.home.name])");
    }

    /** {@code card} and {@code badge} are the source itself, {@code badge} through a set that is not its class's root. */
    @Test
    void theSourceItselfThroughAnotherSet() {
        asDirect("model::Person.all()->project(~[a: x | $x.name, b: x | $x.card.name, c: x | $x.badge.name])",
                "model::Person.all()->project(~[a: x | $x.badge.name, b: x | $x.home.name])",
                "model::Person.all()->filter(x | $x.badge.age > 25)->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.card.name == 'pt2')->project(~[a: x | $x.badge.name])",
                "model::Person.all()->sortBy(x | $x.badge.name)->project(~[a: x | $x.badge.age])",
                "model::Person.all()->groupBy([x | $x.badge.name], [agg(x | $x.badge.age, y | $y->sum())], ['c', 'a'])");
    }

    /** {@code home} and {@code again} are one navigation of the source, {@code other} is it through another set. */
    @Test
    void severalPropertiesOverOneNavigationOfTheSource() {
        asDirect("model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name, c: x | $x.again.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name, c: x | $x.again.code])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name, c: x | $x.other.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.other.country.name, c: x | $x.home.country.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.other.folk.code])",
                "model::Person.all()->filter(x | $x.other.name == $x.home.code)->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.other.country.name == 'lt2')->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.other->exists(c | $c.name == 'cn1'))->project(~[a: x | $x.name])",
                fetch("model::Person", "name, home { name }, again { code }, other { name, country { name } }"));
    }

    @Test
    void whatAFilterReadsBehindANavigation() {
        asDirect("model::Person.all()->filter(x | $x.home.name == 'ct1')->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.country.name == 'lt1')->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.country.cities.name == 'ct3')->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.name->in(['ct2', 'ct3']))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.country.name == $x.born.realm.name)->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk.name->contains('pt2'))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->size() == 2)->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk.name->count() > 0)->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->map(p | $p.home.name)->count() > 1)->project(~[a: x | $x.name])",
                "model::Shape.all()->filter(x | $x.owner.name == 'pt1')->project(~[a: x | $x.name])");
    }

    @Test
    void whetherANavigationFindsSomething() {
        asDirect("model::Person.all()->filter(x | $x.home->isEmpty())->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home->isNotEmpty())->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.country->isEmpty())->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.country->isNotEmpty())->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->isEmpty())->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk.work->isEmpty())->project(~[a: x | $x.name])",
                "model::Country.all()->filter(x | $x.cities.folk->isNotEmpty())->project(~[a: x | $x.name])",
                "model::Shape.all()->filter(x | $x.owner->isEmpty())->project(~[a: x | $x.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->isEmpty()])",
                "model::Person.all()->project(~[a: x | if($x.home->isEmpty(), | 'none', | $x.home.name->toOne())])");
    }

    @Test
    void whetherOneOfThemExists() {
        asDirect("model::Person.all()->filter(x | $x.home->exists(h | $h.name == 'ct1'))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | !$x.home->exists(h | $h.name == 'ct1'))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home->exists(h | $h.country.name == 'lt1'))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home->exists(h | $h.country->isEmpty()))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home->exists(h | $h.country->exists(c | $c.name == 'lt1')))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.folk->exists(p | $p.name == $x.name))->project(~[a: x | $x.name])",
                "model::Person.all()->filter(x | $x.home.folk->filter(p | $p.age > 15)->isNotEmpty())->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.name == 'pt2'))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.work.name == 'ct2'))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.work->isEmpty()))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.work.country->isEmpty()))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.work->exists(w | $w.name == 'ct2')))->project(~[a: x | $x.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->exists(p | $p.work.name == 'ct2')])",
                "model::Country.all()->filter(x | $x.cities->exists(c | $c.folk->exists(p | $p.name == 'pt1')))->project(~[a: x | $x.name])",
                "model::Country.all()->filter(x | $x.cities.folk->exists(p | $p.name == 'pt1'))->project(~[a: x | $x.name])",
                "model::Country.all()->filter(x | $x.cities->exists(c | $c.folk->isEmpty()))->project(~[a: x | $x.name])",
                "model::Shape.all()->filter(x | $x.owner->exists(p | $p.home.name == 'ct2'))->project(~[a: x | $x.name])");
    }

    @Test
    void sortsGroupsAndAggregates() {
        asDirect("model::Person.all()->sortBy(x | $x.home.code)->take(3)->project(~[a: x | $x.name, b: x | $x.home.name])",
                "model::Person.all()->sortBy(x | $x.home.country.name)->project(~[a: x | $x.name])",
                "model::Person.all()->project(~[b: x | $x.home.name])->distinct()",
                "model::Person.all()->groupBy([x | $x.home.name], [agg(x | $x.age, y | $y->sum())], ['c', 'a'])",
                "model::Person.all()->groupBy([x | $x.home.country.name], [agg(x | $x.work.name, y | $y->count())], ['c', 'a'])",
                "model::Person.all()->groupBy([x | $x.name], [agg(x | $x.home.folk.age, y | $y->sum())], ['c', 'a'])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk->size(), c: x | $x.staff->size()])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.age->sum()])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.name->max()])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.home.name->count()])",
                "model::City.all()->filter(x | $x.folk.age->sum() > 30)->project(~[a: x | $x.name])");
    }

    @Test
    void derivedPropertiesAndAssociations() {
        asDirect("model::Person.all()->project(~[a: x | $x.full(), b: x | $x.homeCountry()])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.full()])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.homeCountry()])",
                "model::Person.all()->filter(x | $x.homeCountry() == 'lt1')->project(~[a: x | $x.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.employer.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.employees.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.employees.home.name])",
                "model::City.all()->filter(x | $x.employees->exists(p | $p.name == 'pt1'))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.employees->isEmpty())->project(~[a: x | $x.name])");
    }

    /** A set of the source class, or of the model's, with a filter of its own, and one whose class has milestones. */
    @Test
    void aFilteredOrMilestonedTarget() {
        asDirect("model::Order.all()->project(~[a: x | $x.id, b: x | $x.big.name, c: x | $x.big.land.name])",
                "model::Order.all()->filter(x | $x.big->isEmpty())->project(~[a: x | $x.id])",
                "model::Order.all()->filter(x | $x.big->exists(b | $b.land.name == 'lt3'))->project(~[a: x | $x.id])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.adults.name])",
                "model::City.all()->filter(x | $x.adults->exists(p | $p.name == 'pt3'))->project(~[a: x | $x.name])",
                "model::City.all()->filter(x | $x.adults->isEmpty())->project(~[a: x | $x.name])",
                "model::Order.all()->project(~[a: x | $x.id, b: x | $x.product(%2020-01-01).name, c: x | $x.buyer.home.name])",
                "model::Order.all()->filter(x | $x.product(%2020-01-01)->isEmpty())->project(~[a: x | $x.id])",
                "model::Order.all()->filter(x | $x.product(%2021-06-01)->exists(p | $p.name == 'qt2'))->project(~[a: x | $x.id])",
                "model::Product.all(%2021-06-01)->project(~[a: x | $x.name])");
    }

    @Test
    void whatAGraphFetchReads() {
        asDirect(fetch("model::Person", "name, home { name, country { name, ports { code } } }, work { code }"),
                fetch("model::City", "name, folk { name, work { name, land { code } } }"),
                fetch("model::Country", "name, cities { name, folk { code } }, towns { code }"),
                fetch("model::Person", "name, employer { name, employees { name } }, club { name, members { name } }"),
                fetch("model::City", "name, adults { name }"),
                fetch("model::Shape", "name, owner { name, home { name } }"),
                fetch("model::Order", "id, buyer { name, home { name } }, big { name, land { name } }"),
                fetch("model::Person", "name, homeName"),
                fetch("model::Person", "name, homeName")
                        .replace(".all()", ".all()->filter(x | $x.home.name == 'ct1')->sortBy(x | $x.name)"),
                fetch("model::Person", "name, home { name, folk { code } }")
                        .replace(".all()", ".all()->filter(x | $x.home.country.name == 'lt1')"));
    }

    @Test
    void aModelOverAModel() {
        asDirect("top::Person.all()->project(~[a: x | $x.name, b: x | $x.home.name, c: x | $x.work.code])",
                "top::Person.all()->project(~[a: x | $x.name, b: x | $x.home.folk.code])",
                "top::City.all()->project(~[a: x | $x.name, b: x | $x.folk.work.name])",
                "top::City.all()->project(~[a: x | $x.name, b: x | $x.folk->size()])",
                "top::City.all()->project(~[a: x | $x.name, b: x | $x.folk->filter(p | $p.age > 15).name])",
                "top::Person.all()->filter(x | $x.home.name == 'cn1')->project(~[a: x | $x.name])",
                "top::Person.all()->filter(x | $x.home->isEmpty())->project(~[a: x | $x.name])",
                "top::City.all()->filter(x | $x.folk->isEmpty())->project(~[a: x | $x.name])",
                "top::City.all()->filter(x | $x.folk->exists(p | $p.work.name == 'cn4'))->project(~[a: x | $x.name])",
                fetch("top::Person", "name, home { name, folk { code } }, work { code }"),
                fetch("top::City", "name, folk { name, work { name } }"));
    }

    /** A navigation of the source read inside a transform, a class reached through another set, and an object embedded
     *  in its owner's row. */
    @Test
    void whatATransformReadsThroughANavigation() {
        asDirect("model::Person.all()->project(~[a: x | $x.name, b: x | $x.homeName])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.homeName, c: x | $x.home.name])",
                "model::Person.all()->filter(x | $x.homeName == 'ct1')->project(~[a: x | $x.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.homeName])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.club.name])",
                "model::Person.all()->filter(x | $x.club.name == 'ct1')->project(~[a: x | $x.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.members.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.homeland.name])",
                "model::Person.all()->filter(x | $x.homeland.name == 'lt1')->project(~[a: x | $x.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.address.name])",
                "model::City.all()->filter(x | $x.folk->exists(p | $p.card.name == 'pt1'))->project(~[a: x | $x.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.address.city.name])",
                "model::Person.all()->project(~[a: x | $x.name, b: x | $x.card.place.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.address.name])",
                "model::City.all()->project(~[a: x | $x.name, b: x | $x.folk.card.name])");
    }

    /** What lite cannot read through a transform yet it refuses: the names it finds instead are other things here. */
    @Test
    void whatIsNotReadYetIsRefused() {
        refused("leads to as its rows, which is not supported yet",
                "model::Person.all()->map(x | $x.home)->project(~[a: x | $x.name])",
                "model::Person.all().home->project(~[a: x | $x.name, b: x | $x.country.name])",
                "model::Person.all().home.country->project(~[a: x | $x.name])");
    }

    private static void refused(String reason, String... queries) {
        for (String query : queries) {
            for (String runtime : List.of("model::InOneRT", "model::ChainRT")) {
                String message = assertThrows(NotImplementedException.class, () -> answer(query, runtime),
                        runtime + ": " + query).getMessage();
                assertTrue(message.contains(reason), runtime + ": " + query + " -> " + message);
            }
        }
    }
}
