// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.planner.Lowered;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlWith;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * THE ORDER RULING ON A GRAPH FETCH (the user, 2026-09-20: product SQL carries no ordering the query did not ask for).
 * One that asks for no order writes none, whatever its tree; one that does answers in it, objects and the arrays below
 * them alike.
 */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class GraphFetchOrderTest {

    private static final String MODEL = """
            ###Pure
            Class t::Firm { id: Integer[1]; name: String[1]; city: String[1]; people: t::Person[*]; names: String[*]; offices: t::Office[*]; }
            Class t::Person [ named: $this.name != '' ] { name: String[1]; age: Integer[0..1]; firm: t::Firm[0..1]; addresses: t::Address[*]; }
            Class t::Address { street: String[1]; }
            Class t::Office { place: String[1]; visitors: t::Person[*]; }
            Class t::Pet { ID: Integer[1]; name: String[1]; }
            Class t::Dog extends t::Pet { toys: t::Toy[*]; }
            Class t::Cat extends t::Pet { lives: Integer[1]; }
            Class t::Toy { kind: String[1]; }
            Class t::Company { title: String[1]; staff: t::Person[*]; }
            Class t::Ranked { name: String[1]; }
            Class t::Animal { name: String[1]; }
            Class <<temporal.businesstemporal>> t::Post { name: String[1]; }
            Association t::Ranking { of: t::Firm[0..1]; ranked: t::Ranked[*]; }
            function t::byNameDown(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              #>{t::DB.PERSON}#->sort(~NAME->descending())
            }
            function t::dogsAndCats(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              #>{t::DB.DOG}#->select(~[ID, NAME])->concatenate(#>{t::DB.CAT}#->select(~[ID, NAME]))
            }
            ###Relational
            Database t::DB
            (
              Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), CITY VARCHAR(20))
              Table PERSON (ID INTEGER PRIMARY KEY, FIRM INTEGER, NAME VARCHAR(20), AGE INTEGER)
              Table ADDRESS (ID INTEGER PRIMARY KEY, PERSON INTEGER, STREET VARCHAR(20))
              Table DOG (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table CAT (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), LIVES INTEGER)
              Table TOY (ID INTEGER PRIMARY KEY, DOG INTEGER, KIND VARCHAR(20))
              Table POST (milestoning(business(BUS_FROM=SINCE, BUS_THRU=UNTIL)) ID INTEGER PRIMARY KEY, NAME VARCHAR(20), SINCE DATE, UNTIL DATE)
              Join FirmPerson(FIRM.ID = PERSON.FIRM)
              Join PersonAddress(PERSON.ID = ADDRESS.PERSON)
              Join DogToy(DOG.ID = TOY.DOG)
            )
            ###Mapping
            Mapping t::M
            (
              *t::Firm[f]: Relational
              {
                ~mainTable [t::DB]FIRM
                id: [t::DB]FIRM.ID,
                name: [t::DB]FIRM.NAME,
                city: [t::DB]FIRM.CITY,
                people[p]: [t::DB]@FirmPerson,
                names: [t::DB]@FirmPerson | PERSON.NAME,
                offices ( place: [t::DB]FIRM.CITY, visitors[p]: [t::DB]@FirmPerson )
              }
              *t::Person[p]: Relational
              {
                ~mainTable [t::DB]PERSON
                name: [t::DB]PERSON.NAME,
                age: [t::DB]PERSON.AGE,
                firm[f]: [t::DB]@FirmPerson,
                addresses[a]: [t::DB]@PersonAddress
              }
              *t::Address[a]: Relational { ~mainTable [t::DB]ADDRESS street: [t::DB]ADDRESS.STREET }
              *t::Pet: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(dog, cat) }
              *t::Dog[dog]: Relational { ~mainTable [t::DB]DOG ID: [t::DB]DOG.ID, name: [t::DB]DOG.NAME, toys[toy]: [t::DB]@DogToy }
              *t::Cat[cat]: Relational { ~mainTable [t::DB]CAT ID: [t::DB]CAT.ID, name: [t::DB]CAT.NAME, lives: [t::DB]CAT.LIVES }
              *t::Toy[toy]: Relational { ~mainTable [t::DB]TOY kind: [t::DB]TOY.KIND }
              *t::Ranked[r]: Relation
              {
                ~func t::byNameDown():Relation<Any>[1]
                name: NAME,
                +firmId: Integer[1]: FIRM
              }
              *t::Animal[n]: Relation { ~func t::dogsAndCats():Relation<Any>[1] name: NAME }
              *t::Post[o]: Relational { ~mainTable [t::DB]POST name: [t::DB]POST.NAME }
              t::Ranking: ModelJoin { {of: t::Firm[1], ranked: t::Ranked[1] | $of.id == $ranked.firmId} }
            )
            Mapping t::Companies
            (
              include mapping t::M
              *t::Company: Pure { ~src t::Firm title: $src.name, staff: $src.people }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::Companies ]; connections: [ t::DB: [ c: t::C ] ]; }
            """.replace("type: DuckDB; specification: DuckDB { }; auth: Test;", LaneFloor.backend().connectionBody());

    /** The tables as the database holds them, one with a column the store does not declare. */
    private static final String STORED = MODEL.replace("AGE INTEGER)", "AGE INTEGER, SPARE INTEGER)");

    private Sessions.Session connection;

    @BeforeEach
    void setUp() {
        connection = LaneFloor.backend().openSession();
        try (Fixture tables = Fixture.on(connection)) {
            tables.seed(Compiler.parseModel(STORED).elements(), Map.of(
                    "FIRM", List.of(List.of("1", "Beta", "Oslo"), List.of("2", "Acme", "Rome")),
                    "PERSON", List.of(List.of("1", "1", "Zoe", "30", "7"), List.of("2", "1", "Adam", "50", "7"),
                            Arrays.asList("3", "2", "Mia", null, "7"), List.of("4", "1", "Kim", "40", "7")),
                    "ADDRESS", List.of(List.of("1", "1", "Elm")),
                    "DOG", List.of(List.of("1", "Rex")),
                    "CAT", List.of(List.of("1", "Tom", "9")),
                    "TOY", List.of(List.of("1", "1", "rope")),
                    "POST", List.of(List.of("1", "Clerk", "2020-01-01", "2021-01-01"),
                            List.of("2", "Head", "2021-01-01", "9999-12-31"))));
        }
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    private static final String NAME = "t::Person{name}";

    private static String fetch(String all, String tree) {
        return "|" + all + "->graphFetch(#{" + tree + "}#)->serialize(#{" + tree + "}#)";
    }

    /** Whether the statement lite writes for {@code query} sorts anything, streamed an object a row or answered whole. */
    private static boolean sorts(String query, boolean streamed) {
        return Lowered.lower(Compiler.query(Compiler.compileModel(MODEL), query), "t::RT", streamed).plan().toString()
                .contains("SortKey[");
    }

    /** The objects of {@code query} as it answers them, from a statement that says their order itself: one a select
     *  inside it says, a database need not keep. */
    private String ordered(String query) {
        SqlQuery statement = Lowered.lower(Compiler.query(Compiler.compileModel(MODEL), query), "t::RT", true).plan();
        SqlQuery rows = statement instanceof SqlWith w ? w.body() : statement;
        assertTrue(rows instanceof SqlSelect s && !s.orderBy().isEmpty(), query);
        assertTrue(sorts(query, false), query);
        return answer(query);
    }

    /** The objects of {@code query}, as it answers them. */
    private String answer(String query) {
        return Lean.run(MODEL, query, "t::RT", connection).text().replace("\"", "");
    }

    @Test
    @DisplayName("a fetch that asks for no order writes none, whatever its tree")
    void noOrderIsWrittenThatNoneAskedFor() {
        String deep = "t::Firm{name,people{name,firm{city},addresses{street}}}";
        String checked = "#{t::Person{name,addresses{street}}}#";
        for (String query : List.of(
                fetch("t::Person.all()", NAME),
                fetch("t::Firm.all()", deep),
                fetch("t::Firm.all()->filter(f|$f.name != 'x')->take(1)", deep),
                fetch("t::Firm.all()", "t::Firm{names}"),
                fetch("t::Firm.all()", "t::Firm{offices{place,visitors{name}}}"),
                fetch("t::Pet.all()", "t::Pet{ID,name,->subType(@t::Dog){toys{kind}},->subType(@t::Cat){lives}}"),
                fetch("t::Company.all()", "t::Company{title,staff{name,addresses{street}}}"),
                fetch("t::Animal.all()", "t::Animal{name}"),
                "|t::Person.all()->graphFetchChecked(" + checked + ")->serialize(" + checked + ")",
                "|t::Person.all()->graphFetch(#{t::Person{name}}#)->serialize(#{t::Person{name}}#,"
                        + " meta::pure::graphFetch::execution::alloyConfig(false, false, false, false, true))")) {
            assertFalse(sorts(query, true), query);
            assertFalse(sorts(query, false), query);
        }
        assertTrue(sorts(fetch("t::Person.all()->sortBy(p|$p.name)", NAME), true));
        assertTrue(sorts(fetch("t::Person.all()->sortBy(p|$p.name)", NAME), false));
    }

    @Test
    @DisplayName("its objects are in the order the query asks for, an absent key the largest")
    void theOrderAskedForIsTheAnswers() {
        assertEquals("[{name:Adam},{name:Kim},{name:Mia},{name:Zoe}]",
                answer(fetch("t::Person.all()->sortBy(p|$p.name)", NAME)));
        assertEquals("[{name:Zoe},{name:Mia},{name:Kim},{name:Adam}]",
                answer(fetch("t::Person.all()->sortByReversed(p|$p.name)", NAME)));
        assertEquals("[{name:Zoe},{name:Kim},{name:Adam},{name:Mia}]",
                answer(fetch("t::Person.all()->sortBy(p|$p.age)", NAME)));
        assertEquals("[{name:Mia},{name:Adam},{name:Kim},{name:Zoe}]",
                answer(fetch("t::Person.all()->sortByReversed(p|$p.age)", NAME)));
    }

    @Test
    @DisplayName("the order asked for holds beside children, and picks the rows of a limit")
    void theOrderAskedForHoldsBesideChildren() {
        String withChildren = "t::Person{name,firm{city},addresses{street}}";
        String adam = "{name:Adam,firm:{city:Oslo},addresses:[]}";
        String kim = "{name:Kim,firm:{city:Oslo},addresses:[]}";
        String mia = "{name:Mia,firm:{city:Rome},addresses:[]}";
        String zoe = "{name:Zoe,firm:{city:Oslo},addresses:[{street:Elm}]}";
        assertEquals("[" + String.join(",", zoe, mia, kim, adam) + "]",
                answer(fetch("t::Person.all()->sortByReversed(p|$p.name)", withChildren)));
        assertEquals("[" + zoe + "," + mia + "]",
                answer(fetch("t::Person.all()->sortByReversed(p|$p.name)->take(2)", withChildren)));
        assertEquals("[" + kim + "," + mia + "]",
                answer(fetch("t::Person.all()->sortBy(p|$p.name)->drop(1)->take(2)", withChildren)));
        assertEquals("[{title:Acme},{title:Beta}]",
                answer(fetch("t::Company.all()->sortBy(c|$c.title)", "t::Company{title}")));
    }

    @Test
    @DisplayName("a union's objects are sorted and cut together, not each set's apart")
    void aUnionIsSortedAndCutAsOne() {
        assertEquals("[{name:Tom},{name:Rex}]", answer(fetch("t::Pet.all()->sortByReversed(p|$p.name)", "t::Pet{name}")));
        assertEquals("[{name:Rex}]", answer(fetch("t::Pet.all()->sortBy(p|$p.name)->take(1)", "t::Pet{name}")));
        assertEquals("[{name:Tom}]", answer(fetch("t::Pet.all()->sortBy(p|$p.name)->drop(1)", "t::Pet{name}")));
        assertEquals("[{name:Rex,toys:[{kind:rope}]}]", answer(
                fetch("t::Pet.all()->sortBy(p|$p.name)->slice(0,1)", "t::Pet{name,->subType(@t::Dog){toys{kind}}}")));
    }

    @Test
    @DisplayName("collections put together are the first's objects, then the next one's, each in the order asked of it")
    void collectionsPutTogetherComeInTurn() {
        String adam = "{name:Adam,age:50}";
        String kim = "{name:Kim,age:40}";
        String mia = "{name:Mia,age:null}";
        String zoe = "{name:Zoe,age:30}";
        String zoeThenAdam = "|t::Person.all()->filter(p|$p.name == 'Zoe')"
                + "->concatenate(t::Person.all()->filter(p|$p.name == 'Adam'))";
        assertEquals("[" + zoe + "," + adam + "]", ordered(zoeThenAdam));
        assertEquals("[" + String.join(",", zoe, adam, kim) + "]",
                ordered(zoeThenAdam + "->concatenate(t::Person.all()->filter(p|$p.name == 'Kim'))"));
        assertEquals("[" + String.join(",", adam, kim, mia, zoe, zoe, mia, kim, adam) + "]", ordered(
                "|t::Person.all()->sortBy(p|$p.name)->concatenate(t::Person.all()->sortByReversed(p|$p.name))"));
        assertEquals("[" + String.join(",", zoe, mia, adam) + "]", ordered("|t::Person.all()"
                + "->sortByReversed(p|$p.name->toLower())->take(2)"
                + "->concatenate(t::Person.all()->filter(p|$p.name == 'Adam'))"));
        assertEquals("[{ID:1,name:Tom},{ID:1,name:Rex},{ID:1,name:Rex}]", ordered(
                "|t::Pet.all()->sortByReversed(p|$p.name)->concatenate(t::Pet.all()->filter(p|$p.name == 'Rex'))"));
        // one side reads a linked object, the other none
        assertEquals("[" + String.join(",", mia, adam, kim, zoe, kim) + "]", ordered("|t::Person.all()"
                + "->sortBy(p|$p.name)->sortBy(p|$p.firm.name->toOne())->distinct()"
                + "->concatenate(t::Person.all()->filter(p|$p.name == 'Kim'))"));
        // one side reached through a link, the other not
        assertEquals("[" + mia + "," + kim + "]", ordered("|t::Firm.all()->filter(f|$f.name == 'Acme').people"
                + "->concatenate(t::Person.all()->filter(p|$p.name == 'Kim'))"));
    }

    @Test
    @DisplayName("collections put together are counted by their objects; what lite cannot do with them it refuses by name")
    void collectionsPutTogetherAreCounted() {
        String all = "t::Person.all()";
        String none = "t::Person.all()->filter(p|$p.name == 'x')";
        assertEquals(8L, value(all + "->concatenate(" + all + ")->size()"));
        assertEquals(12L, value(all + "->concatenate(" + all + ")->concatenate(" + all + ")->count()"));
        assertEquals(5L, value("t::Firm.all()->filter(f|$f.name == 'Acme').people->concatenate(" + all + ")->size()"));
        assertEquals(5L, value(all + "->sortBy(p|$p.name)->take(1)->concatenate(" + all + ")->size()"));
        assertEquals(0L, value(none + "->concatenate(" + none + ")->size()"));
        assertEquals(true, value(none + "->concatenate(" + none + ")->isEmpty()"));
        assertEquals(false, value(none + "->concatenate(" + none + ")->isNotEmpty()"));
        assertEquals(true, value(none + "->concatenate(" + all + ")->isNotEmpty()"));
        // a query's own run of them, between the two and the count
        String run = "->from(t::M, t::RT)";
        assertEquals(8L, value(all + "->concatenate(" + all + ")" + run + "->size()"));
        assertEquals(true, value(none + "->concatenate(" + none + ")" + run + "->isEmpty()"));
        assertEquals(8L, value(all + "->concatenate(" + all + ")" + run + "->project(~[n: p|$p.name])->size()"));
        // cut, they are one list; legend-engine counts them so
        assertEquals(3L, value(all + "->concatenate(" + all + ")->take(3)->size()"));
        assertEquals(7L, value(all + "->concatenate(" + all + ")->drop(1)->size()"));
        assertEquals(7L, value(all + "->concatenate(" + all + ")->slice(1, 9)->size()"));
        assertEquals(8L, value(all + "->concatenate(" + all + ")->toOne()->size()"));
        Map.of("reverse()", "'meta::pure::functions::collection::reverse'",
                "toOneMany()", "'meta::pure::functions::multiplicity::toOneMany'",
                "distinct()", "each of their objects once").forEach((operation, what) -> {
                    String asked = all + "->concatenate(" + all + ")->" + operation + "->size()";
                    String said = assertThrows(NotImplementedException.class, () -> value(asked), asked).getMessage();
                    assertTrue(said.contains("a query over several lists of objects put together reads " + what), said);
                });
    }

    private Object value(String query) {
        return Lean.run(MODEL, "|" + query, "t::RT", connection).value();
    }

    @Test
    @DisplayName("objects of two dates put together say each its own")
    void objectsPutTogetherAreEachItsOwnSides() {
        String clerk = "{name:Clerk,businessDate:2020-06-01}";
        String head = "{name:Head,businessDate:2021-06-01}";
        assertEquals("[" + clerk + "," + head + "]",
                ordered("|t::Post.all(%2020-06-01)->concatenate(t::Post.all(%2021-06-01))"));
        assertEquals("[" + String.join(",", head, clerk, head) + "]", ordered("|t::Post.all(%2021-06-01)"
                + "->sortBy(p|$p.name)->concatenate(t::Post.all(%2020-06-01))->concatenate(t::Post.all(%2021-06-01))"));
    }

    @Test
    @DisplayName("distinct objects are in the order asked for, before them or after, each once")
    void distinctObjectsAreInTheOrderAskedFor() {
        assertEquals("[{name:Adam},{name:Kim},{name:Mia},{name:Zoe}]",
                ordered(fetch("t::Person.all()->distinct()->sortBy(p|$p.name->toLower())", NAME)));
        assertEquals("[{name:Zoe},{name:Mia}]",
                ordered(fetch("t::Person.all()->distinct()->sortByReversed(p|$p.name->toLower())->take(2)", NAME)));
        assertEquals("[{name:Adam},{name:Kim},{name:Mia},{name:Zoe}]",
                ordered(fetch("t::Person.all()->sortBy(p|$p.name->toLower())->distinct()", NAME)));
        String byFirm = "t::Person.all()->sortBy(p|$p.name)->sortBy(p|$p.firm.name->toOne())";
        assertEquals("[{name:Mia},{name:Adam},{name:Kim},{name:Zoe}]",
                ordered(fetch(byFirm + "->distinct()", NAME)));
        assertEquals("[{name:Mia},{name:Adam},{name:Zoe}]",
                ordered(fetch(byFirm + "->filter(p|$p.name != 'Kim')->distinct()", NAME)));
        assertEquals("[{name:Acme},{name:Beta}]",
                ordered(fetch("t::Firm.all()->sortBy(f|$f.people->size())->distinct()", "t::Firm{name}")));
        String byAnyone = answer(fetch("t::Firm.all()->sortBy(f|$f.people.name->toOne())->distinct()", "t::Firm{name}"));
        assertTrue(List.of("[{name:Acme},{name:Beta}]", "[{name:Beta},{name:Acme}]").contains(byAnyone), byAnyone);
    }

    @Test
    @DisplayName("an object reached by a link is itself, whatever it was reached from: three people's two firms are two")
    void theFirmsOfThreePeopleAreTwo() {
        assertEquals("[{value:2}]", answer("|t::Person.all()->filter(p|$p.name != 'Kim').firm->removeDuplicates()->size()"));
    }

    @Test
    @DisplayName("an array below is in the order of the relation it is read from")
    void aSortedRelationsRowsKeepTheirOrder() {
        assertEquals("[{name:Acme,ranked:[{name:Mia}]},{name:Beta,ranked:[{name:Zoe},{name:Kim},{name:Adam}]}]",
                answer(fetch("t::Firm.all()->sortBy(f|$f.name)", "t::Firm{name,ranked{name}}")));
    }
}
